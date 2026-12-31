package com.pms.finance.mail.internal;

import com.pms.finance.platform.security.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import static org.assertj.core.api.Assertions.*;

class MailPolicyTest {
    static CurrentUser user(String id,String role) {
        return new CurrentUser(id,"ama","Ama", "ama@personal.example",Set.of(role),Set.of(),Set.of(),null,"finance-web","2",false);
    }
    @Test void everyStaffRoleGetsMailButPortalAndServicesDoNot() {
        for(String role:Roles.ALL) {
            if(Roles.isPortal(role)) assertThatThrownBy(()->MailPolicy.staff(user("a",role))).isInstanceOf(AccessDeniedException.class);
            else assertThatCode(()->MailPolicy.staff(user("a",role))).doesNotThrowAnyException();
        }
        assertThatThrownBy(()->MailPolicy.staff(CurrentUser.SYSTEM)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->MailPolicy.staff(user("a","unknown"))).isInstanceOf(AccessDeniedException.class);
    }
    @Test void addressesAreValidatedAndHeaderInjectionIsRejected() {
        assertThat(MailPolicy.addresses("Ama <AMA@example.org>, kojo@example.org, AMA@example.org")).containsExactly("ama@example.org","kojo@example.org");
        assertThatThrownBy(()->MailPolicy.addresses("ama@example.org\r\nBcc: attacker@example.org")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->MailPolicy.addresses("not-an-address")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->MailPolicy.addresses("all:ama@example.org;")).isInstanceOf(RuntimeException.class);
    }
    @Test void anUnrelatedLoginEmailCannotClaimACompanyMailbox() {
        String a=MailPolicy.automaticAddress(user("a","employee"),"cement.example");
        assertThat(a).startsWith("ama.").endsWith("@cement.example");
        assertThat(a).isEqualTo(MailPolicy.automaticAddress(user("a","employee"),"cement.example"));
        assertThat(a).isNotEqualTo(MailPolicy.automaticAddress(user("b","employee"),"cement.example"));
    }
}
