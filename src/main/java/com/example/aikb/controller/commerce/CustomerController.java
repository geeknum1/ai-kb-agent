package com.example.aikb.controller.commerce;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.model.entity.BizCustomer;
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
        return Result.ok(customerService.create(tenant(), customer));
    }

    @PutMapping("/{id}")
    public Result<BizCustomer> update(@PathVariable("id") Long id, @RequestBody BizCustomer customer) {
        return Result.ok(customerService.update(tenant(), id, customer));
    }

    private String tenant() {
        return AuthContext.require().tenantId();
    }
}