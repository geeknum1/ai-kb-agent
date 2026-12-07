package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("biz_after_sale")
public class BizAfterSale {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String afterSaleNo;
    private String orderNo;
    private String type;
    private String reason;
    private String items;
    private String status;
    private Integer evidenceCount;
    private String approvalTaskNo;
    private BigDecimal amount;
    private String tenantId;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}