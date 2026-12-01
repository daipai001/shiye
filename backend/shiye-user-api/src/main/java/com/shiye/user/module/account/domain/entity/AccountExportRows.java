package com.shiye.user.module.account.domain.entity;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 账户导出/注销使用的只读行，字段与 SQL 列一一对应。
 */
public final class AccountExportRows {

    private AccountExportRows() {
    }

    @Data
    public static class ArticleRow {
        private Long id;
        private String title;
        private String url;
        private String domain;
        private String summary;
        private String contentText;
        private String status;
        private Long wordCount;
        private Long teamId;
        private LocalDateTime createdAt;
    }

    @Data
    public static class ArticleTagRow {
        private Long articleId;
        private String name;
    }

    @Data
    public static class ArticleFolderRow {
        private Long articleId;
        private String folderPath;
    }

    @Data
    public static class ConversationRow {
        private Long id;
        private String title;
        private String scopeType;
        private String scopeId;
        private String model;
        private LocalDateTime createdAt;
    }

    @Data
    public static class MessageRow {
        private Long id;
        private Long conversationId;
        private String role;
        private String content;
        private String model;
        private String status;
        private LocalDateTime createdAt;
    }

    @Data
    public static class CitationRow {
        private Long messageId;
        private Long articleId;
        private Long chunkId;
        private Integer rank;
        private BigDecimal score;
        private String quote;
    }

    @Data
    public static class TeamRow {
        private Long id;
        private String name;
        private String role;
        private String status;
        private LocalDateTime joinedAt;
    }

    @Data
    public static class ExportSizeRow {
        private Long articleCount;
        private Long contentChars;
    }

    @Data
    public static class FileRow {
        private Long id;
        private String originalName;
        private String mimeType;
        private Long sizeBytes;
        private String sha256;
        private String status;
        private LocalDateTime createdAt;
    }
}
