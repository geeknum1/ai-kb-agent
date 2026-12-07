package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;

@Data
@TableName("biz_order_item")
public class BizOrderItem {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String orderNo;
    private String sku;
    private String productName;
    private BigDecimal price;
    private Integer qty;
    private BigDecimal amount;
}