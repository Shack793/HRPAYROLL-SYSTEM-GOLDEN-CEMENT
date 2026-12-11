package com.pms.finance.platform.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.pms.finance.platform.security.CurrentUser;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class LiveHubTest {
    @Test
    @SuppressWarnings("unchecked")
    void presenceNamesBelongToTheTaggedPeopleAndCountEachPersonOnceAcrossTabs() {
        ObjectProvider<LiveAudience> audiences = mock(ObjectProvider.class);
        when(audiences.orderedStream()).thenAnswer(ignored -> Stream.of(
                (LiveAudience) user -> user.id().startsWith("sales-") ? Set.of("sales") : Set.of("customer")));
        LiveHub hub = new LiveHub(audiences);
        CurrentUser dede = person("customer-1", "  Dede Tetteh  ");
        hub.subscribe(dede);
        hub.subscribe(dede);
        hub.subscribe(person("sales-1", "Efua Owusu"));
        hub.subscribe(person("sales-2", "Yaw Boateng"));
        hub.subscribe(person("sales-3", "Efua Mensah"));

        assertThat(hub.onlineNames("customer")).containsExactly("Dede");
        assertThat(hub.onlineNames("sales")).containsExactly("Efua", "Efua", "Yaw");
        assertThat(hub.onlineNames(LiveHub.userTag("sales-2"))).containsExactly("Yaw");
        assertThat(hub.onlineNames("missing")).isEmpty();
        assertThat(hub.online("customer")).isEqualTo(1);
    }

    private static CurrentUser person(String id, String name) {
        return new CurrentUser(id, id, name, null, Set.of(), Set.of(), Set.of(), null, "finance-web", "1", false);
    }
}
