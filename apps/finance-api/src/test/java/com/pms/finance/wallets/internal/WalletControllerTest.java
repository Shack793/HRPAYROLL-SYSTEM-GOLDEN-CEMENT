package com.pms.finance.wallets.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pms.finance.receivables.ReceivablesApi;
import java.math.BigDecimal;
import java.util.UUID;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;

class WalletControllerTest {
    @Test
    void settlementReachesReceivablesThroughTheServiceProxy() {
        ReceivablesApi receivables = mock(ReceivablesApi.class);
        UUID customerId = UUID.randomUUID();
        when(receivables.applyDeposits(customerId, null)).thenReturn(new BigDecimal("450.00"));
        WalletService target = new WalletService(null, null, receivables, null, null, null, null, null, null, null);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice((MethodInterceptor) invocation -> invocation.proceed());
        WalletService proxy = (WalletService) factory.getProxy();
        var controller = new WalletService.WalletController(proxy);

        assertThat(controller.settleAll(customerId)).containsEntry("applied", new BigDecimal("450.00"));
        verify(receivables).applyDeposits(customerId, null);
    }
}
