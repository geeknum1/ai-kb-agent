package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 租户级 AI 配额策略。缺失时回落到 application.yml 的 ai.quota 默认值。
 */
@Data
@TableName("ai_quota_policy")
public class AiQuotaPolicy {
    @TableId(type = IdType.AUTO)
    private Integer id;
    private String tenantId;
    private Integer dailyRequestLimit;
    private Integer dailyTokenLimit;
    private Integer enabled;
    private LocalDateTime updateTime;
}
