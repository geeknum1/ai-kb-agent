package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("retrieval_log")
public class RetrievalLog {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String requestId;
    private String scene;
    private Long appId;
    private Long kbId;
    private String tenantId;
    private String userId;
    private String question;
    private Integer hitCount;
    private Double topScore;
    private Integer elapsedMs;
    private String sources;
    private LocalDateTime createTime;
}
