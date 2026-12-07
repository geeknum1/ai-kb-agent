package com.example.aikb.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识库应用：把 prompt、检索参数、绑定知识库从代码里外置成可配置实体。
 */
@Data
@TableName("kb_app")
public class KbApp {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String name;
    private String description;
    private String systemPrompt;
    /** Prompt 变量，JSON 对象字符串 */
    private String promptVariables;
    private Integer version;
    private Integer topK;
    private Double minScore;
    private Integer recallTopN;
    private Boolean hybridEnabled;
    private Double semanticWeight;
    private Double lexicalWeight;
    /** 逗号分隔的知识库 id，空表示租户下全部知识库 */
    private String kbIds;
    /** 逗号分隔的工具白名单，空表示该应用可调用全部业务工具 */
    private String toolNames;
    /** 应用级每日请求上限，空表示沿用全局配额 */
    private Integer dailyRequestLimit;
    /** 应用级每日 Token 上限，空表示沿用全局配额 */
    private Integer dailyTokenLimit;
    private String apiKey;
    private String tenantId;
    private Boolean status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
