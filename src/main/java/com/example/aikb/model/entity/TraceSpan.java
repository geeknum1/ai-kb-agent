package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 一次请求中的一段耗时（业务网关 / AI 服务 / 工具回调都往这张表里写）。
 */
@Data
@TableName("trace_span")
public class TraceSpan {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String traceId;
    private String service;
    private String name;
    private Long startEpochMs;
    private Integer durationMs;
    private String status;
    private String attrs;
    private LocalDateTime createTime;
}
