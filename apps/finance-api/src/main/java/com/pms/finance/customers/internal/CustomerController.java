package com.pms.finance.customers.internal;

import com.pms.finance.platform.Tin;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.customers.internal.CustomerService.Contact;
import com.pms.finance.customers.internal.CustomerService.CustomerInput;
import com.pms.finance.platform.PageResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Customers")
@RestController
@RequestMapping("/api/v1/customers")
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
public class CustomerController {

    private final CustomerService service;

    public CustomerController(CustomerService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<CustomerView> search(@RequestParam(required = false) String q,
                                           @RequestParam(required = false) String segment,
                                           @RequestParam(required = false) String category,
                                           @RequestParam(required = false) String accountType,
                                           @RequestParam(required = false) String status,
                                           @RequestParam(required = false) Integer page,
                                           @RequestParam(required = false) Integer size) {
        return service.search(q, segment, category, accountType, status, page, size);
    }

    @GetMapping("/{id}")
    public CustomerView get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('PERM_CUSTOMERS_EDIT')")
    public CustomerView create(@RequestBody CustomerInput in) {
        // Every customer registers with a TIN: it prints on their tax invoices and receipts.
        // It starts pending: the sales manager reviews it and the finance manager approves it before it can order.
        return service.register(new CustomerInput(in.id(), in.name(), Tin.required(in.tin()), in.segment(), in.accountType(), in.termsDays(),
                in.creditLimit(), in.billingPolicy(), in.priceListId(), in.vatRegistered(), in.whtAgent(), in.vatWithholdingAgent(),
                in.email(), in.phone(), in.address(), in.region(), in.externalRef(), in.walletLowThreshold(), "PENDING",
                in.category(), in.tradeName(), in.gpsAddress(), in.taxClass()));
    }

    @PostMapping("/{id}/submit")
    @PreAuthorize("hasAuthority('PERM_CUSTOMERS_EDIT')")
    public CustomerView resubmit(@PathVariable UUID id) {
        return service.resubmit(id);
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('PERM_CUSTOMERS_EDIT')")
    public CustomerView update(@PathVariable UUID id, @RequestBody CustomerInput in) {
        return service.update(id, in);
    }

    @PostMapping("/{id}/credit-limit")
    @PreAuthorize("hasAuthority('PERM_CREDIT_LIMITS_EDIT')")
    public Map<String, Object> creditLimit(@PathVariable UUID id, @RequestBody LimitInput in) {
        return service.changeCreditLimit(id, in.creditLimit(), in.reason());
    }

    @GetMapping("/{id}/contacts")
    public List<Contact> contacts(@PathVariable UUID id) {
        return service.contacts(id);
    }

    @PostMapping("/{id}/contacts")
    @PreAuthorize("hasAuthority('PERM_CUSTOMERS_EDIT')")
    public Contact addContact(@PathVariable UUID id, @RequestBody Contact in) {
        return service.addContact(id, in);
    }

    @DeleteMapping("/{id}/contacts/{contactId}")
    @PreAuthorize("hasAuthority('PERM_CUSTOMERS_EDIT')")
    public void removeContact(@PathVariable UUID id, @PathVariable UUID contactId) {
        service.removeContact(id, contactId);
    }

    public record LimitInput(BigDecimal creditLimit, String reason) {
    }
}
