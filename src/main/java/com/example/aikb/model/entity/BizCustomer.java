package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("biz_customer")
public class BizCustomer {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String name;
    private String phone;
    private String level;
    private Integer totalOrders;
    private BigDecimal totalAmount;
    private String tags;
    private String tenantId;
    private LocalDateTime createTime;
}