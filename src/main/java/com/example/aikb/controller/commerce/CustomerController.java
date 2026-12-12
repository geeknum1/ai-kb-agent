package com.example.aikb.controller.commerce;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.model.entity.BizCustomer;
import com.example.aikb.service.AuditService;
import com.example.aikb.service.commerce.CustomerService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/customer")
@RequiredArgsConstructor
public class CustomerController {

    private final CustomerService customerService;
    private final AuditService auditService;

    @GetMapping
    public Result<List<BizCustomer>> list(@RequestParam(value = "keyword", required = false) String keyword) {
        return Result.ok(customerService.list(tenant(), keyword));
    }

    @GetMapping("/{id}")
    public Result<BizCustomer> detail(@PathVariable("id") Long id) {
        return Result.ok(customerService.require(tenant(), id));
    }

    @GetMapping("/{id}/profile")
    public Result<java.util.Map<String, Object>> profile(@PathVariable("id") Long id) {
        return Result.ok(customerService.profile(tenant(), id));
    }

    @PostMapping
    public Result<BizCustomer> create(@RequestBody BizCustomer customer) {
        BizCustomer created = customerService.create(tenant(), customer);
        auditService.record(AuditService.CUSTOMER_CREATE, "customer:" + created.getId(),
                "新建客户 " + created.getName(), true);
        return Result.ok(created);
    }

    @PutMapping("/{id}")
    public Result<BizCustomer> update(@PathVariable("id") Long id, @RequestBody BizCustomer customer) {
        BizCustomer updated = customerService.update(tenant(), id, customer);
        auditService.record(AuditService.CUSTOMER_UPDATE, "customer:" + id,
                "更新客户 " + updated.getName(), true);
        return Result.ok(updated);
    }

    private String tenant() {
        return AuthContext.require().tenantId();
    }
}
