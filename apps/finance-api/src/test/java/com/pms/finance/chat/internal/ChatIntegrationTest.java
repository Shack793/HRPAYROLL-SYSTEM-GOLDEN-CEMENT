package com.pms.finance.chat.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.pms.finance.chat.internal.ChatService.ConversationView;
import com.pms.finance.chat.internal.ChatService.MessageView;
import com.pms.finance.chat.internal.ChatService.OpenRequest;
import com.pms.finance.chat.internal.ChatService.SendRequest;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.ConflictException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.internal.PricingService;
import com.pms.finance.sales.internal.LoadingService;
import com.pms.finance.sales.internal.OrderService;
import com.pms.finance.sales.internal.Sales;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Messages: a distributor talks to Sales and Accounts at any time and to the plant desks about its own trucks; a retailer
 * talks only to its distributor; staff talk desk to desk and one to one. A desk is everyone at it: the first to answer
 * takes the conversation. Nobody reads a conversation they are not a party to, except the supervisors of a desk.
 */
@SpringBootTest
@ActiveProfiles("test")
class ChatIntegrationTest {

    static final CurrentUser FINANCE = person("t-fin", "Test Finance", Roles.FINANCE_OFFICER);
    static final CurrentUser MANAGER = person("t-salesmanager", "Kwaku Mensah", Roles.SALES_MANAGER);
    static final CurrentUser OFFICER = person("t-salesofficer", "Efua Owusu", Roles.SALES_OFFICER);
    static final CurrentUser OFFICER2 = person("t-salesofficer2", "Yaw Boateng", Roles.SALES_OFFICER);
    static final CurrentUser GATE = person("t-gate", "Kofi Boakye", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser OPERATOR = person("t-wb-operator", "Ama Owusu", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser PACKING = person("t-packing", "Esi Mensah", Roles.FINISHED_GOODS_OFFICER);
    static final CurrentUser SUPERVISOR = person("t-ops-supervisor", "Akosua Darko", Roles.OPERATIONS_SUPERVISOR);
    static final CurrentUser CASHIER = person("t-cashier", "Abena Ofori", Roles.CASHIER);
    static final byte[] PNG = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jh0kAAAAASUVORK5CYII=");

    @Autowired ChatService chat;
    @Autowired ChatJobs jobs;
    @Autowired JdbcClient jdbc;
    @Autowired CustomerService customers;
    @Autowired PricingService pricing;
    @Autowired OrderService orders;
    @Autowired LoadingService loading;
    @MockitoBean StaffApi staff;

    UUID priceList;

    @BeforeEach
    void setUp() {
        when(staff.withRole(anyString())).thenReturn(List.of());
        when(staff.withRole(Roles.WEIGHBRIDGE_OPERATOR)).thenReturn(List.of(member(OPERATOR), member(GATE)));
        when(staff.withRole(Roles.SALES_OFFICER)).thenReturn(List.of(member(OFFICER), member(OFFICER2)));
        as(FINANCE, () -> {
            pricing.upsertProduct(new PricingService.ProductInput("CEM-SALES-50", "Test cement 42.5R, 50 kg", "CEMENT_BAGGED", "BAG",
                    new BigDecimal("50"), null, "STD", true, "LOCAL"));
            return null;
        });
        priceList = jdbc.sql("SELECT id FROM pricing.price_lists WHERE code = 'TEST-CHAT'").query(UUID.class).optional().orElseGet(() -> {
            UUID id = Ids.newId();
            jdbc.sql("INSERT INTO pricing.price_lists (id, code, name) VALUES (:id, 'TEST-CHAT', 'Test chat prices')").param("id", id).update();
            jdbc.sql("""
                    INSERT INTO pricing.price_list_items (id, price_list_id, sku, uom, min_qty, unit_price, valid_from)
                    VALUES (:i, :l, 'CEM-SALES-50', 'BAG', 0, 75.00, '2025-01-01')""").param("i", Ids.newId()).param("l", id).update();
            return id;
        });
    }

    @Test
    void aDistributorTalksToSalesAndTheFirstToAnswerTakesIt() {
        CustomerView c = distributor();
        CurrentUser owner = portal(c, "Owner", Roles.DISTRIBUTOR);

        // Opening the conversation sends nothing: it starts with the first message.
        ConversationView draft = as(owner, () -> chat.open(to("DESK", "SALES", null, null, null, null)));
        assertThat(draft.id()).isNull();
        assertThat(draft.other().label()).isEqualTo("Sales");
        UUID sameTap = UUID.randomUUID();
        ConversationView started = as(owner, () -> chat.open(to("DESK", "SALES", null, null, "Is my order approved?", sameTap)));
        UUID id = started.id();
        assertThat(started.last().body()).isEqualTo("Is my order approved?");

        // A retry (the same message id) is stored once; opening again finds the same conversation.
        as(owner, () -> chat.send(id, new SendRequest("Is my order approved?", sameTap, null)));
        assertThat(as(owner, () -> chat.messages(id, null, null))).hasSize(1);
        assertThat(as(owner, () -> chat.open(to("DESK", "SALES", null, null, null, null))).id()).isEqualTo(id);

        // Everyone at the Sales desk sees it waiting, unread; the weighbridge and gate never do.
        for (CurrentUser u : List.of(OFFICER, OFFICER2, MANAGER)) {
            ConversationView seen = one(as(u, () -> chat.list("unassigned", null, null)), id);
            assertThat(seen.unread()).isEqualTo(1);
            assertThat(seen.other().label()).isEqualTo(c.name());
            assertThat(seen.waitingSince()).isNotNull();
        }
        assertThat(as(OFFICER, chat::unread).messages()).isGreaterThanOrEqualTo(1);
        assertThat(as(GATE, () -> chat.list("all", null, null))).noneMatch(v -> v.id().equals(id));
        assertThatThrownBy(() -> as(GATE, () -> chat.messages(id, null, null))).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> as(CASHIER, () -> chat.send(id, new SendRequest("Hi", null, null)))).isInstanceOf(NotFoundException.class);

        // One officer takes it; the other is told who has it.
        ConversationView taken = as(OFFICER, () -> chat.claim(id));
        assertThat(taken.me().assigneeName()).isEqualTo("Efua Owusu");
        assertThatThrownBy(() -> as(OFFICER2, () -> chat.claim(id))).isInstanceOf(ConflictException.class)
                .hasMessageContaining("Efua Owusu");
        assertThat(as(OFFICER2, () -> chat.list("mine", null, null))).noneMatch(v -> v.id().equals(id));
        assertThat(as(OFFICER, () -> chat.list("mine", null, null))).anyMatch(v -> v.id().equals(id));

        // Reading clears the badge and tells the distributor it was seen; the answer is no longer waiting.
        MessageView answer = as(OFFICER, () -> chat.send(id, new SendRequest("Yes, it went to loading this morning.", null, null)));
        assertThat(answer.side()).isEqualTo(taken.mySide());
        ConversationView mine = one(as(OFFICER, () -> chat.list("all", null, null)), id);
        assertThat(mine.unread()).isZero();
        assertThat(mine.waitingSince()).isNull();
        ConversationView theirs = one(as(owner, () -> chat.list("unread", null, null)), id);
        assertThat(theirs.unread()).isEqualTo(1);
        as(owner, () -> {
            chat.read(id, answer.id());
            return null;
        });
        assertThat(one(as(OFFICER, () -> chat.list("all", null, null)), id).otherReadId()).isEqualTo(answer.id());
        assertThat(as(owner, () -> chat.list("unread", null, null))).noneMatch(v -> v.id().equals(id));

        // Search reaches into the messages themselves.
        assertThat(as(OFFICER, () -> chat.list("all", "loading this morn", null))).anyMatch(v -> v.id().equals(id));
        assertThat(as(OFFICER, () -> chat.list("all", "nothing like this " + Ids.newToken(), null))).noneMatch(v -> v.id().equals(id));

        // Resolved, then a new message opens it again.
        assertThat(as(OFFICER, () -> chat.resolve(id)).status()).isEqualTo("RESOLVED");
        as(owner, () -> chat.send(id, new SendRequest("One more thing", null, null)));
        assertThat(as(OFFICER, () -> chat.conversation(id)).status()).isEqualTo("OPEN");
    }

    @Test
    void aDistributorWritesToThePlantDesksOnlyAboutItsOwnTrucks() {
        CustomerView c = distributor(), other = distributor();
        CurrentUser owner = portal(c, "Owner", Roles.DISTRIBUTOR);
        Sales.SlipView slip = slip(c);
        Sales.SlipView theirs = slip(other);

        assertRule(() -> as(owner, () -> chat.open(to("DESK", "GATE", null, null, "Where is my truck?", null))));
        assertRule(() -> as(owner, () -> chat.open(to("DESK", "GATE", "SLIP", theirs.id(), "Where is it?", null))));
        assertRule(() -> as(owner, () -> chat.open(to("DESK", "APPOINTMENTS", "SLIP", slip.id(), "Hello", null))));
        ConversationView atGate = as(owner, () -> chat.open(to("DESK", "GATE", "SLIP", slip.id(), "My driver is at the gate", null)));
        assertThat(atGate.topicRef()).isEqualTo(slip.slipNo());
        assertThat(as(GATE, () -> chat.list("trucks", slip.slipNo(), null))).anyMatch(v -> v.id().equals(atGate.id()));
        // Weighbridge operators run the gate, so every one of them sees it.
        assertThat(as(OPERATOR, () -> chat.list("all", null, null))).anyMatch(v -> v.id().equals(atGate.id()));

        // The gate writes back to the distributor about that truck; a plant desk can't open a chat about nothing in particular.
        assertRule(() -> as(GATE, () -> chat.open(to("CUSTOMER", c.id().toString(), null, null, "Hello", null))));
        assertThat(as(GATE, () -> chat.open(to("CUSTOMER", c.id().toString(), "SLIP", slip.id(), null, null))).id()).isEqualTo(atGate.id());
        // A screen that knows only the slip names its distributor as "TOPIC".
        assertThat(as(GATE, () -> chat.open(to("CUSTOMER", "TOPIC", "SLIP", slip.id(), null, null))).id()).isEqualTo(atGate.id());
        assertRule(() -> as(GATE, () -> chat.open(to("CUSTOMER", "TOPIC", null, null, "Hello", null))));

        // The operations supervisor reads and joins the gate's conversations; it counts on their badge only once they write.
        ConversationView watched = one(as(SUPERVISOR, () -> chat.list("all", null, null)), atGate.id());
        assertThat(watched.watching()).isTrue();
        int before = as(SUPERVISOR, chat::unread).conversations();
        as(SUPERVISOR, () -> chat.send(atGate.id(), new SendRequest("The supervisor is on it.", null, null)));
        as(owner, () -> chat.send(atGate.id(), new SendRequest("Thanks", null, null)));
        assertThat(as(SUPERVISOR, chat::unread).conversations()).isEqualTo(before + 1);
        // Sales manager supervises Sales and Accounts, not the gate.
        assertThatThrownBy(() -> as(MANAGER, () -> chat.messages(atGate.id(), null, null))).isInstanceOf(NotFoundException.class);
    }

    @Test
    void theLoadingBayTalksToTheWeighbridgeAndStaffWriteToEachOther() {
        CustomerView c = distributor();
        Sales.SlipView slip = slip(c);

        ConversationView bay = as(PACKING, () -> chat.open(to("DESK", "WEIGHBRIDGE", "SLIP", slip.id(), "600 bags on, ready to weigh", null)));
        assertThat(bay.me().label()).isEqualTo("Loading bay");
        assertThat(bay.other().label()).isEqualTo("Weighbridge");
        assertThat(one(as(OPERATOR, () -> chat.list("unread", null, null)), bay.id()).topicDetail()).contains(slip.vehicleReg());
        assertThat(as(c, "Owner", () -> chat.list("all", null, null))).noneMatch(v -> v.id().equals(bay.id()));
        assertRule(() -> as(PACKING, () -> chat.open(to("DESK", "LOADING_BAY", null, null, "Me", null))));

        // One to one, with anyone on the staff list; never with a distributor's people.
        ConversationView dm = as(GATE, () -> chat.open(to("USER", OPERATOR.id(), null, null, "Coming over", null)));
        assertThat(dm.kind()).isEqualTo("DIRECT");
        assertThat(one(as(OPERATOR, () -> chat.list("all", null, null)), dm.id()).other().label()).isEqualTo("Kofi Boakye");
        assertThatThrownBy(() -> as(PACKING, () -> chat.messages(dm.id(), null, null))).isInstanceOf(NotFoundException.class);
        assertRule(() -> as(GATE, () -> chat.open(to("USER", "t-not-staff-" + Ids.newToken(), null, null, "Hi", null))));
        assertThat(as(GATE, () -> chat.contacts("ama")).people()).extracting(ChatService.PersonContact::name).contains("Ama Owusu");
    }

    @Test
    void aRetailerTalksOnlyToItsOwnDistributor() {
        CustomerView c = distributor(), other = distributor();
        CurrentUser owner = portal(c, "Owner", Roles.DISTRIBUTOR);
        CurrentUser shop = portal(c, "Ama Retail", Roles.RETAILER);
        addRetailer(c, shop);

        assertRule(() -> as(shop, () -> chat.open(to("DESK", "SALES", null, null, "Hello", null))));
        assertRule(() -> as(shop, () -> chat.open(to("CUSTOMER", other.id().toString(), null, null, "Hello", null))));
        ConversationView talk = as(shop, () -> chat.open(to("CUSTOMER", c.id().toString(), null, null, "Do you have 50 bags?", null)));
        assertThat(talk.kind()).isEqualTo("RETAILER");
        assertThat(one(as(owner, () -> chat.list("unread", null, null)), talk.id()).other().label()).isEqualTo("Ama Retail");
        assertThat(as(owner, () -> chat.contacts(null)).people()).extracting(ChatService.PersonContact::name).contains("Ama Retail");
        // Golden Cement staff never see it.
        for (CurrentUser u : List.of(OFFICER, MANAGER, SUPERVISOR)) {
            assertThatThrownBy(() -> as(u, () -> chat.messages(talk.id(), null, null))).isInstanceOf(NotFoundException.class);
        }
        // Nor does the retailer see the distributor's conversations with the desks.
        ConversationView sales = as(owner, () -> chat.open(to("DESK", "SALES", null, null, "Price list please", null)));
        assertThatThrownBy(() -> as(shop, () -> chat.messages(sales.id(), null, null))).isInstanceOf(NotFoundException.class);
        // A suspended retailer has no Messages at all.
        jdbc.sql("UPDATE sales.distributor_users SET active = false WHERE user_id = :u").param("u", shop.id()).update();
        assertThatThrownBy(() -> as(shop, () -> chat.list("all", null, null))).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aDistributorWhoLeavesADesksReplyUnreadForTenMinutesGetsOneTextMessage() {
        CustomerView c = distributor();
        jdbc.sql("UPDATE customers.customers SET phone = '+233244555111' WHERE id = :c").param("c", c.id()).update();
        CurrentUser owner = portal(c, "Owner", Roles.DISTRIBUTOR);
        UUID id = as(owner, () -> chat.open(to("DESK", "ACCOUNTS", null, null, "Did my payment arrive?", null))).id();
        as(CASHIER, () -> chat.send(id, new SendRequest("Yes, receipt RC-1 is on your account.", null, null)));
        jobs.nudge();
        assertThat(nudges(id)).isZero(); // not ten minutes yet

        jdbc.sql("UPDATE chat.messages SET created_at = created_at - interval '11 minutes' WHERE conversation_id = :c").param("c", id).update();
        jobs.nudge();
        jobs.nudge();
        assertThat(nudges(id)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT body FROM notifications.outbox WHERE related_id = :c").param("c", id).query(String.class).single())
                .contains("Accounts sent you a message");

        // Read: nothing more. A later reply nudges again once it has waited too.
        as(owner, () -> {
            chat.read(id, Long.MAX_VALUE);
            return null;
        });
        as(CASHIER, () -> chat.send(id, new SendRequest("Anything else?", null, null)));
        jdbc.sql("UPDATE chat.messages SET created_at = created_at - interval '11 minutes' WHERE conversation_id = :c").param("c", id).update();
        jobs.nudge();
        assertThat(nudges(id)).isEqualTo(2);
    }

    @Test
    void filesAreForTheConversationTheyWereSentIn() {
        CustomerView c = distributor(), other = distributor();
        CurrentUser owner = portal(c, "Owner", Roles.DISTRIBUTOR);
        CurrentUser stranger = portal(other, "Stranger", Roles.DISTRIBUTOR);

        assertRule(() -> as(owner, () -> chat.upload("note.txt", "hello".getBytes())));
        ChatService.AttachmentView file = as(owner, () -> chat.upload("../../teller slip.png", PNG));
        assertThat(file.fileName()).isEqualTo("teller slip.png");
        assertThat(file.contentType()).isEqualTo("image/png");
        assertThatThrownBy(() -> as(stranger, () -> chat.attachment(file.id()))).isInstanceOf(NotFoundException.class);

        ConversationView sent = as(owner, () -> chat.open(new OpenRequest("DESK", "ACCOUNTS", null, null, null, null, null, file.id())));
        assertThat(sent.last().attachment()).isTrue();
        assertThat(as(CASHIER, () -> chat.attachment(file.id())).data()).isEqualTo(PNG);
        assertThatThrownBy(() -> as(stranger, () -> chat.attachment(file.id()))).isInstanceOf(NotFoundException.class);
        // A file goes with one message only.
        assertRule(() -> as(owner, () -> chat.send(sent.id(), new SendRequest("again", null, file.id()))));
    }

    /* ------------------------------------------------------------ helpers */

    private long nudges(UUID conversation) {
        return jdbc.sql("SELECT count(*) FROM notifications.outbox WHERE related_id = :c AND channel = 'SMS'").param("c", conversation)
                .query(Long.class).single();
    }

    private static ConversationView one(List<ConversationView> list, UUID id) {
        return list.stream().filter(v -> id.equals(v.id())).findFirst().orElseThrow(() -> new AssertionError("Not listed: " + id));
    }

    private static OpenRequest to(String type, String key, String topicType, UUID topicId, String body, UUID clientId) {
        return new OpenRequest(type, key, null, topicType, topicId, body, clientId, null);
    }

    private Sales.SlipView slip(CustomerView c) {
        Sales.OrderView o = as(OFFICER, () -> orders.create(new Sales.OrderInput(c.id(),
                List.of(new Sales.LineInput("CEM-SALES-50", BigDecimal.valueOf(600))), "PICKUP", null, LocalDate.now(), null, null, true)));
        as(MANAGER, () -> orders.approve(o.id(), null));
        Sales.SlipView slip = loading.forOrder(o.id()).get(0);
        String reg = "GC " + (1000 + (int) (Math.random() * 9000)) + "-26";
        as(portal(c, "Owner", Roles.DISTRIBUTOR), () -> orders.assignTrucks(o.id(),
                List.of(new Sales.TruckAssignment(slip.id(), null, reg, "Kofi Asante", "+233244000111"))));
        return loading.get(slip.id());
    }

    private CustomerView distributor() {
        CustomerView c = as(FINANCE, () -> customers.create(new CustomerService.CustomerInput(null, "Chat distributor " + Ids.newToken().substring(0, 6),
                null, "DISTRIBUTOR", "ACCOUNT", 30, new BigDecimal("1000000"), "PER_DELIVERY", priceList, true, false, false, null, null, null,
                "Greater Accra", null, null, null)));
        jdbc.sql("INSERT INTO sales.assignments (customer_id, officer_id, officer_name) VALUES (:c, :o, :n)")
                .param("c", c.id()).param("o", OFFICER.id()).param("n", OFFICER.displayName()).update();
        return c;
    }

    private void addRetailer(CustomerView c, CurrentUser u) {
        jdbc.sql("""
                INSERT INTO sales.distributor_users (user_id, customer_id, name, email, access, retailer_role_at)
                VALUES (:u, :c, :n, :e, 'BUYER', now())""")
                .param("u", u.id()).param("c", c.id()).param("n", u.displayName()).param("e", u.id() + "@test.invalid").update();
    }

    private <T> T as(CustomerView c, String name, Supplier<T> work) {
        return as(portal(c, name, Roles.DISTRIBUTOR), work);
    }

    private static CurrentUser portal(CustomerView c, String name, String role) {
        Set<String> roles = Set.of(role);
        String id = "t-" + role + "-" + c.id().toString().substring(0, 8) + "-" + name.replace(' ', '-').toLowerCase();
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), c.id(), "finance-web", "1", false);
    }

    private static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }

    private static StaffApi.Member member(CurrentUser u) {
        return new StaffApi.Member(u.id(), u.username(), u.displayName(), null, true);
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void assertRule(Runnable r) {
        assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class);
    }

    private interface Runnable {
        void run();
    }
}
