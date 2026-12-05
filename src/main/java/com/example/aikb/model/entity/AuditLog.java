package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("audit_log")
public class AuditLog {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String requestId;
    private String userId;
    private String tenantId;
    /** 动作类型，如 LOGIN_SUCCESS、DOC_DELETE */
    private String action;
    /** 操作对象：用户名、文档 ID 等 */
    private String target;
    private String detail;
    private String ip;
    /** 1=成功，0=失败 */
    private Integer success;
    private LocalDateTime createTime;
}
