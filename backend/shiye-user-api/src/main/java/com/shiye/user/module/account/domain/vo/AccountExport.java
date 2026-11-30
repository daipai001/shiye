package com.shiye.user.module.account.domain.vo;

import com.shiye.user.module.settings.domain.vo.PluginSettingsVO;
import com.shiye.user.module.usage.domain.vo.QuotaVO;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 账户数据导出文件 export.json 的结构。
 */
public record AccountExport(
        LocalDateTime exportedAt,
        Profile profile,
        List<Article> articles,
        List<Conversation> conversations,
        List<Team> teams,
        List<File> files,
        PluginSettingsVO pluginSettings
) {

    public record Profile(
            String id,
            String email,
            String displayName,
            String avatarUrl,
            String status,
            boolean emailVerified,
            LocalDateTime createdAt,
            QuotaVO quota
    ) {
    }

    public record Article(
            String id,
            String title,
            String url,
            String domain,
            String summary,
            String content,
            String status,
            Long wordCount,
            String teamId,
            LocalDateTime createdAt,
            List<String> tags,
            List<String> folders
    ) {
    }

    public record Conversation(
            String id,
            String title,
            String scopeType,
            String scopeId,
            String model,
            LocalDateTime createdAt,
            List<Message> messages
    ) {
    }

    public record Message(
            String id,
            String role,
            String content,
            String model,
            String status,
            LocalDateTime createdAt,
            List<Citation> citations
    ) {
    }

    public record Citation(
            String articleId,
            String chunkId,
            Integer rank,
            BigDecimal score,
            String quote
    ) {
    }

    public record Team(
            String id,
            String name,
            String role,
            String status,
            LocalDateTime joinedAt
    ) {
    }

    public record File(
            String id,
            String originalName,
            String mimeType,
            Long sizeBytes,
            String sha256,
            String status,
            LocalDateTime createdAt
    ) {
    }
}
