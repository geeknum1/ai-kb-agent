package com.example.aikb.controller.commerce;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.model.entity.BizRule;
import com.example.aikb.service.AuditService;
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
    private final AuditService auditService;

    @GetMapping
    public Result<List<BizRule>> list(@RequestParam(value = "keyword", required = false) String keyword) {
        return Result.ok(ruleService.list(tenant(), keyword));
    }

    @PostMapping
    public Result<BizRule> create(@RequestBody BizRule rule) {
        BizRule created = ruleService.create(tenant(), rule);
        auditService.record(AuditService.RULE_CREATE, created.getRuleCode(),
                "新建业务规则 " + created.getTitle(), true);
        return Result.ok(created);
    }

    @PutMapping("/{id}")
    public Result<BizRule> update(@PathVariable("id") Long id, @RequestBody BizRule rule) {
        BizRule updated = ruleService.update(tenant(), id, rule);
        auditService.record(AuditService.RULE_UPDATE, updated.getRuleCode(),
                "更新业务规则 " + updated.getTitle() + "，启用=" + updated.getEnabled(), true);
        return Result.ok(updated);
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        BizRule existing = ruleService.require(tenant(), id);
        ruleService.delete(tenant(), id);
        auditService.record(AuditService.RULE_DELETE, existing.getRuleCode(),
                "删除业务规则 " + existing.getTitle(), true);
        return Result.ok();
    }

    private String tenant() {
        return AuthContext.require().tenantId();
    }
}
