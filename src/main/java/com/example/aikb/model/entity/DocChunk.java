package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("doc_chunk")
public class DocChunk {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long docId;
    private Integer chunkIndex;
    private String sectionTitle;
    private String content;
    private String contentHash;
    private Integer charCount;
    private String tenantId;
    private Boolean enabled;
    private LocalDateTime createTime;
}
