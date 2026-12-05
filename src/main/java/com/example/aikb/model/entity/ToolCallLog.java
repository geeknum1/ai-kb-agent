package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("tool_call_log")
public class ToolCallLog {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String requestId;
    private String sessionId;
    private String userId;
    private String tenantId;
    private String toolName;
    private String args;
    private String resultSummary;
    private Boolean success;
    private Integer elapsedMs;
    private LocalDateTime createTime;
}
