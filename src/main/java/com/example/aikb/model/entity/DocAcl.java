package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文档授权记录。无记录 = 租户内默认可见；有记录 = 仅列出的主体可见。
 */
@Data
@TableName("doc_acl")
public class DocAcl {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long docId;
    private String tenantId;
    /** USER / ROLE */
    private String subjectType;
    private String subjectValue;
    private LocalDateTime createTime;
}
