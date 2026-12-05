package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("kb_app_version")
public class KbAppVersion {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long appId;
    private Integer version;
    private String systemPrompt;
    private String promptVariables;
    private String createdBy;
    private LocalDateTime createTime;
}
