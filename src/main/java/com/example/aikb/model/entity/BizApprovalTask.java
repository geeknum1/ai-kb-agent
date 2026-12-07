package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("biz_approval_task")
public class BizApprovalTask {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String taskNo;
    private String bizType;
    private String bizNo;
    private BigDecimal amount;
    private String reason;
    private String status;
    private String approver;
    /** 审批意见：通过/驳回时填写 */
    private String remark;
    private String tenantId;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}