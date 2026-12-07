package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_rule")
public class BizRule {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String ruleCode;
    private String title;
    private String content;
    private String category;
    private Integer enabled;
    private String tenantId;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}