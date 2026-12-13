package com.pms.finance.integration.internal;

import com.pms.finance.platform.Json;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * RabbitMQ (profile {@code rabbit}). Finance publishes its events to the topic exchange
 * {@code finance.events} (routing keys invoice.issued, receipt.posted, refund.requested,
 * payout.requested, ...). It consumes {@code payment.confirmed} from the Payments module's
 * {@code payments.events} exchange through its own durable queue, with a dead-letter queue.
 */
@Configuration
@Profile("rabbit")
class RabbitConfig {

    static final String FINANCE_EVENTS = "finance.events";
    static final String PAYMENTS_EVENTS = "payments.events";
    static final String PAYMENT_QUEUE = "finance.payment-confirmed";

    @Bean
    Declarables financeTopology() {
        TopicExchange finance = new TopicExchange(FINANCE_EVENTS, true, false);
        TopicExchange payments = new TopicExchange(PAYMENTS_EVENTS, true, false);
        Queue dlq = QueueBuilder.durable(PAYMENT_QUEUE + ".dlq").build();
        Queue queue = QueueBuilder.durable(PAYMENT_QUEUE).deadLetterExchange("").deadLetterRoutingKey(dlq.getName()).build();
        Binding binding = BindingBuilder.bind(queue).to(payments).with("payment.confirmed");
        return new Declarables(finance, payments, dlq, queue, binding);
    }

    @Component
    @Profile("rabbit")
    static class PaymentListener {

        private static final Logger log = LoggerFactory.getLogger(PaymentListener.class);

        private final PaymentIntake intake;
        private final Json json;
        private final JdbcClient jdbc;

        PaymentListener(PaymentIntake intake, Json json, JdbcClient jdbc) {
            this.intake = intake;
            this.json = json;
            this.jdbc = jdbc;
        }

        @RabbitListener(queues = PAYMENT_QUEUE)
        @Transactional
        public void onPayment(Message message) {
            String id = message.getMessageProperties().getMessageId();
            PaymentIntake.PaymentConfirmed p = json.read(new String(message.getBody(), java.nio.charset.StandardCharsets.UTF_8),
                    PaymentIntake.PaymentConfirmed.class);
            String key = id != null ? id : "payment:" + p.paymentId();
            int fresh = jdbc.sql("INSERT INTO integration.inbox (message_id, source, message_type) VALUES (:id, 'payments', 'payment.confirmed') ON CONFLICT DO NOTHING")
                    .param("id", key).update();
            if (fresh == 0) {
                log.info("Payment message {} already processed", key);
                return;
            }
            CurrentUserProvider.runAs(CurrentUser.system("Payments module"), () -> intake.handle(p));
        }
    }
}
