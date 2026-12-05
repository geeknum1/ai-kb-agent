package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("document_doc")
public class DocumentDoc {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String fileName;
    private String fileType;
    private Long fileSize;
    private String contentHash;
    private Integer chunkCount;
    private String status;
    private String storagePath;
    private String uploader;
    private String tenantId;
    private Long kbId;

    /**
     * 解析失败原因。成功后要写回 null，默认策略会跳过 null 字段导致旧的错误信息一直挂着，
     * 这里改成总是更新。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String errorMessage;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
