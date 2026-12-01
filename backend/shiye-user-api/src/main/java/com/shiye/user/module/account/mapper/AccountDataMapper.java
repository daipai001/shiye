package com.shiye.user.module.account.mapper;

import com.shiye.user.module.account.domain.entity.AccountExportRows;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 账户导出与注销的跨模块数据访问。
 *
 * <p>账户生命周期是横跨资料/问答/用量/团队的运营能力，因此集中在本模块，
 * 由 AccountService 编排各模块 Service 完成文件和向量清理。</p>
 */
@Mapper
public interface AccountDataMapper {

    @Select("""
            SELECT COUNT(*) AS article_count,
                   COALESCE(SUM(CHAR_LENGTH(content_text)), 0) AS content_chars
            FROM articles
            WHERE user_id = #{userId} AND deleted_at IS NULL
            """)
    AccountExportRows.ExportSizeRow findExportSize(@Param("userId") long userId);

    @Select("""
            SELECT id, title, url, domain, summary, content_text, status, word_count,
                   team_id, created_at
            FROM articles
            WHERE user_id = #{userId} AND deleted_at IS NULL
            ORDER BY id
            """)
    List<AccountExportRows.ArticleRow> findArticles(@Param("userId") long userId);

    @Select("""
            SELECT at.article_id, t.name
            FROM article_tags at
            JOIN tags t ON t.id = at.tag_id
            WHERE at.user_id = #{userId}
            ORDER BY at.article_id, t.name
            """)
    List<AccountExportRows.ArticleTagRow> findArticleTags(@Param("userId") long userId);

    @Select("""
            SELECT article_id, folder_path
            FROM article_folders
            WHERE user_id = #{userId}
            ORDER BY article_id, id
            """)
    List<AccountExportRows.ArticleFolderRow> findArticleFolders(@Param("userId") long userId);

    @Select("""
            SELECT id, title, scope_type, scope_id, model, created_at
            FROM conversations
            WHERE user_id = #{userId} AND deleted_at IS NULL
            ORDER BY id
            """)
    List<AccountExportRows.ConversationRow> findConversations(@Param("userId") long userId);

    @Select("""
            SELECT id, conversation_id, role, content, model, status, created_at
            FROM messages
            WHERE user_id = #{userId}
            ORDER BY conversation_id, id
            """)
    List<AccountExportRows.MessageRow> findMessages(@Param("userId") long userId);

    @Select("""
            SELECT message_id, article_id, chunk_id, `rank`, score, quote
            FROM citations
            WHERE user_id = #{userId}
            ORDER BY message_id, `rank`, id
            """)
    List<AccountExportRows.CitationRow> findCitations(@Param("userId") long userId);

    @Select("""
            SELECT t.id, t.name, m.role, m.status, m.joined_at
            FROM team_members m
            JOIN teams t ON t.id = m.team_id
            WHERE m.user_id = #{userId} AND m.status = 'ACTIVE' AND t.deleted_at IS NULL
            ORDER BY t.id
            """)
    List<AccountExportRows.TeamRow> findTeams(@Param("userId") long userId);

    @Select("""
            SELECT id, original_name, mime_type, size_bytes, sha256, status, created_at
            FROM file_assets
            WHERE user_id = #{userId} AND deleted_at IS NULL
            ORDER BY id
            """)
    List<AccountExportRows.FileRow> findFiles(@Param("userId") long userId);

    @Delete("""
            DELETE FROM article_team_tags
            WHERE article_id IN (SELECT id FROM articles WHERE user_id = #{userId})
            """)
    int deleteArticleTeamTags(@Param("userId") long userId);

    @Delete("""
            DELETE FROM article_team_folders
            WHERE article_id IN (SELECT id FROM articles WHERE user_id = #{userId})
            """)
    int deleteArticleTeamFolders(@Param("userId") long userId);

    @Delete("DELETE FROM article_tags WHERE user_id = #{userId}")
    int deleteArticleTags(@Param("userId") long userId);

    @Delete("DELETE FROM article_folders WHERE user_id = #{userId}")
    int deleteArticleFolders(@Param("userId") long userId);

    @Delete("DELETE FROM article_chunks WHERE user_id = #{userId}")
    int deleteArticleChunks(@Param("userId") long userId);

    @Delete("DELETE FROM ingest_tasks WHERE user_id = #{userId}")
    int deleteIngestTasks(@Param("userId") long userId);

    @Delete("DELETE FROM citations WHERE user_id = #{userId}")
    int deleteCitations(@Param("userId") long userId);

    @Delete("DELETE FROM messages WHERE user_id = #{userId}")
    int deleteMessages(@Param("userId") long userId);

    @Delete("DELETE FROM conversations WHERE user_id = #{userId}")
    int deleteConversations(@Param("userId") long userId);

    @Delete("DELETE FROM message_feedback WHERE user_id = #{userId}")
    int deleteMessageFeedback(@Param("userId") long userId);

    @Delete("DELETE FROM ai_usage WHERE user_id = #{userId}")
    int deleteAiUsage(@Param("userId") long userId);

    @Delete("DELETE FROM ai_usage_daily WHERE user_id = #{userId}")
    int deleteAiUsageDaily(@Param("userId") long userId);

    @Delete("DELETE FROM user_usage_monthly WHERE user_id = #{userId}")
    int deleteUserUsageMonthly(@Param("userId") long userId);

    @Delete("DELETE FROM usage_reservations WHERE user_id = #{userId}")
    int deleteUsageReservations(@Param("userId") long userId);

    @Delete("DELETE FROM bookmark_items WHERE user_id = #{userId}")
    int deleteBookmarkItems(@Param("userId") long userId);

    @Delete("DELETE FROM bookmark_imports WHERE user_id = #{userId}")
    int deleteBookmarkImports(@Param("userId") long userId);

    @Delete("DELETE FROM bookmark_folders WHERE user_id = #{userId}")
    int deleteBookmarkFolders(@Param("userId") long userId);

    @Delete("DELETE FROM tags WHERE user_id = #{userId}")
    int deleteTags(@Param("userId") long userId);

    @Delete("DELETE FROM articles WHERE user_id = #{userId}")
    int deleteArticles(@Param("userId") long userId);

    @Delete("DELETE FROM email_tokens WHERE user_id = #{userId}")
    int deleteEmailTokens(@Param("userId") long userId);

    @Delete("DELETE FROM extension_auth_codes WHERE user_id = #{userId}")
    int deleteExtensionAuthCodes(@Param("userId") long userId);

    @Delete("""
            DELETE FROM refresh_tokens
            WHERE subject_type = 'USER' AND subject_id = #{userId}
            """)
    int deleteRefreshTokens(@Param("userId") long userId);

    @Delete("DELETE FROM idempotency_keys WHERE user_id = #{userId}")
    int deleteIdempotencyKeys(@Param("userId") long userId);

    @Delete("DELETE FROM user_plugin_settings WHERE user_id = #{userId}")
    int deleteUserPluginSettings(@Param("userId") long userId);

    @Delete("""
            DELETE FROM rag_eval_results
            WHERE run_id IN (SELECT id FROM rag_eval_runs WHERE user_id = #{userId})
            """)
    int deleteRagEvalResults(@Param("userId") long userId);

    @Delete("DELETE FROM rag_eval_runs WHERE user_id = #{userId}")
    int deleteRagEvalRuns(@Param("userId") long userId);

    @Delete("DELETE FROM rag_eval_cases WHERE user_id = #{userId}")
    int deleteRagEvalCases(@Param("userId") long userId);
}
