package com.example.aikb.service.commerce;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.common.BizException;
import com.example.aikb.mapper.BizRuleMapper;
import com.example.aikb.model.entity.BizRule;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

@Service
@RequiredArgsConstructor
public class RuleService {

    private final BizRuleMapper ruleMapper;

    public List<BizRule> list(String tenantId, String keyword) {
        return ruleMapper.selectList(new LambdaQueryWrapper<BizRule>()
                .eq(BizRule::getTenantId, tenantId)
                .and(StringUtils.hasText(keyword), w -> w.like(BizRule::getRuleCode, keyword)
                        .or().like(BizRule::getTitle, keyword).or().like(BizRule::getContent, keyword))
                .orderByAsc(BizRule::getRuleCode));
    }

    public BizRule require(String tenantId, Long id) {
        BizRule rule = ruleMapper.selectOne(new LambdaQueryWrapper<BizRule>()
                .eq(BizRule::getTenantId, tenantId).eq(BizRule::getId, id));
        if (rule == null) {
            throw new BizException(404, "规则不存在：" + id);
        }
        return rule;
    }

    /** 先按编码精确匹配，再退回标题/正文模糊匹配，供 Agent 的 queryRule 工具使用。 */
    public BizRule findByCodeOrKeyword(String tenantId, String keyword) {
        if (!StringUtils.hasText(keyword)) {
            throw new BizException(400, "ruleCode 不能为空");
        }
        BizRule rule = ruleMapper.selectOne(new LambdaQueryWrapper<BizRule>()
                .eq(BizRule::getTenantId, tenantId)
                .eq(BizRule::getRuleCode, keyword)
                .eq(BizRule::getEnabled, 1)
                .last("limit 1"));
        if (rule != null) {
            return rule;
        }
        return ruleMapper.selectOne(new LambdaQueryWrapper<BizRule>()
                .eq(BizRule::getTenantId, tenantId)
                .eq(BizRule::getEnabled, 1)
                .and(w -> w.like(BizRule::getTitle, keyword).or().like(BizRule::getContent, keyword))
                .last("limit 1"));
    }

    public BizRule create(String tenantId, BizRule rule) {
        if (!StringUtils.hasText(rule.getRuleCode()) || !StringUtils.hasText(rule.getContent())) {
            throw new BizException(400, "规则编码与内容不能为空");
        }
        rule.setId(null);
        rule.setTenantId(tenantId);
        if (rule.getEnabled() == null) {
            rule.setEnabled(1);
        }
        ruleMapper.insert(rule);
        return rule;
    }

    public BizRule update(String tenantId, Long id, BizRule patch) {
        BizRule current = require(tenantId, id);
        current.setTitle(patch.getTitle() == null ? current.getTitle() : patch.getTitle());
        current.setContent(patch.getContent() == null ? current.getContent() : patch.getContent());
        current.setCategory(patch.getCategory() == null ? current.getCategory() : patch.getCategory());
        current.setEnabled(patch.getEnabled() == null ? current.getEnabled() : patch.getEnabled());
        ruleMapper.updateById(current);
        return current;
    }

    public void delete(String tenantId, Long id) {
        BizRule current = require(tenantId, id);
        ruleMapper.deleteById(current.getId());
    }
}