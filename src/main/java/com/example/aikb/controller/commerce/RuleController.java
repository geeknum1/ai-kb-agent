package com.example.aikb.controller.commerce;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.model.entity.BizRule;
import com.example.aikb.service.commerce.RuleService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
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
@RequestMapping("/api/rule")
@RequiredArgsConstructor
public class RuleController {

    private final RuleService ruleService;

    @GetMapping
    public Result<List<BizRule>> list(@RequestParam(value = "keyword", required = false) String keyword) {
        return Result.ok(ruleService.list(tenant(), keyword));
    }

    @PostMapping
    public Result<BizRule> create(@RequestBody BizRule rule) {
        return Result.ok(ruleService.create(tenant(), rule));
    }

    @PutMapping("/{id}")
    public Result<BizRule> update(@PathVariable("id") Long id, @RequestBody BizRule rule) {
        return Result.ok(ruleService.update(tenant(), id, rule));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        ruleService.delete(tenant(), id);
        return Result.ok();
    }

    private String tenant() {
        return AuthContext.require().tenantId();
    }
}