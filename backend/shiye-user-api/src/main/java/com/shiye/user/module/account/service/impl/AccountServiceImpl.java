package com.shiye.user.module.account.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.user.common.ai.vector.ChunkVectorStore;
import com.shiye.user.common.ratelimit.MinuteRateLimiter;
import com.shiye.user.module.account.domain.dto.AccountDeleteRequest;
import com.shiye.user.module.account.domain.entity.AccountExportRows;
import com.shiye.user.module.account.domain.vo.AccountExport;
import com.shiye.user.module.account.mapper.AccountDataMapper;
import com.shiye.user.module.account.service.AccountService;
import com.shiye.user.module.auth.domain.vo.UserSummary;
import com.shiye.user.module.auth.service.AuthService;
import com.shiye.user.module.file.service.FileAssetService;
import com.shiye.user.module.settings.domain.vo.PluginSettingsVO;
import com.shiye.user.module.settings.service.UserPluginSettingsService;
import com.shiye.user.module.team.service.TeamService;
import com.shiye.user.module.usage.service.UsageService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
public class AccountServiceImpl implements AccountService {

    private static final String EXPORT_README = """
            拾页账户数据导出
            ================

            export.json
              账户资料、资料库（含正文/摘要/标签/文件夹）、会话与消息/引用、
              团队身份、上传文件元数据和插件偏好。

            usage.csv
              该账户的全部 AI 用量明细，包含 token、成本、耗时和状态。

            说明
              1. 导出不包含密码哈希、refresh token、API Key。
              2. 资料切片和向量是正文的派生数据，未单独导出。
              3. 备份中的历史副本会按备份保留策略自然过期。
            """;

    private final AuthService authService;
    private final TeamService teamService;
    private final FileAssetService fileAssetService;
    private final ChunkVectorStore vectorStore;
    private final UsageService usageService;
    private final UserPluginSettingsService pluginSettingsService;
    private final AccountDataMapper accountDataMapper;
    private final ObjectMapper objectMapper;
    private final MinuteRateLimiter rateLimiter;

    @org.springframework.beans.factory.annotation.Value("${shiye.account.export.max-articles:5000}")
    private int maxArticles = 5000;

    @org.springframework.beans.factory.annotation.Value("${shiye.account.export.max-content-chars:20000000}")
    private long maxContentChars = 20_000_000L;

    public AccountServiceImpl(AuthService authService,
                              TeamService teamService,
                              FileAssetService fileAssetService,
                              ChunkVectorStore vectorStore,
                              UsageService usageService,
                              UserPluginSettingsService pluginSettingsService,
                              AccountDataMapper accountDataMapper,
                              ObjectMapper objectMapper,
                              MinuteRateLimiter rateLimiter) {
        this.authService = authService;
        this.teamService = teamService;
        this.fileAssetService = fileAssetService;
        this.vectorStore = vectorStore;
        this.usageService = usageService;
        this.pluginSettingsService = pluginSettingsService;
        this.accountDataMapper = accountDataMapper;
        this.objectMapper = objectMapper;
        this.rateLimiter = rateLimiter;
    }

    @Override
    @Transactional(readOnly = true)
    public void export(long userId, OutputStream outputStream) {
        MinuteRateLimiter.RateLimitResult limit = rateLimiter.hit(
                "account-export", String.valueOf(userId), 1);
        if (limit != null && limit.exceeded()) {
            throw new BizException(ErrorCode.RATE_LIMITED, "导出过于频繁，请 1 分钟后再试");
        }
        AccountExportRows.ExportSizeRow size = accountDataMapper.findExportSize(userId);
        if (size != null) {
            long articles = size.getArticleCount() == null ? 0 : size.getArticleCount();
            long chars = size.getContentChars() == null ? 0 : size.getContentChars();
            if (articles > maxArticles || chars > maxContentChars) {
                throw new BizException(ErrorCode.CONFLICT,
                        "数据量过大，请联系管理员分批导出");
            }
        }
        AccountExport export = buildExport(userId);
        String usageCsv = usageService.exportCsv(userId, null, null, null, null);
        try (ZipOutputStream zip = new ZipOutputStream(outputStream, StandardCharsets.UTF_8)) {
            put(zip, "export.json",
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(export));
            put(zip, "usage.csv", usageCsv.getBytes(StandardCharsets.UTF_8));
            put(zip, "README.txt", EXPORT_README.getBytes(StandardCharsets.UTF_8));
            zip.finish();
        } catch (IOException ex) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "导出数据失败");
        }
    }

    @Override
    @Transactional
    public void delete(long userId, AccountDeleteRequest request) {
        authService.verifyPassword(userId, request.password());
        if (teamService.ownsAnyTeam(userId)) {
            throw new BizException(ErrorCode.CONFLICT, "请先转让团队所有权或解散团队");
        }

        // 先清外部副作用，再删数据库；失败时用户可重试，避免留下可访问的隐私数据。
        vectorStore.clearUser(userId);
        fileAssetService.deleteAllForUser(userId);
        teamService.removeAllMemberships(userId);

        accountDataMapper.deleteArticleTeamTags(userId);
        accountDataMapper.deleteArticleTeamFolders(userId);
        accountDataMapper.deleteArticleTags(userId);
        accountDataMapper.deleteArticleFolders(userId);
        accountDataMapper.deleteArticleChunks(userId);
        accountDataMapper.deleteIngestTasks(userId);
        accountDataMapper.deleteCitations(userId);
        accountDataMapper.deleteMessages(userId);
        accountDataMapper.deleteConversations(userId);
        accountDataMapper.deleteMessageFeedback(userId);
        accountDataMapper.deleteAiUsage(userId);
        accountDataMapper.deleteAiUsageDaily(userId);
        accountDataMapper.deleteUserUsageMonthly(userId);
        accountDataMapper.deleteUsageReservations(userId);
        accountDataMapper.deleteBookmarkItems(userId);
        accountDataMapper.deleteBookmarkImports(userId);
        accountDataMapper.deleteBookmarkFolders(userId);
        accountDataMapper.deleteTags(userId);
        accountDataMapper.deleteArticles(userId);
        accountDataMapper.deleteEmailTokens(userId);
        accountDataMapper.deleteExtensionAuthCodes(userId);
        accountDataMapper.deleteRefreshTokens(userId);
        accountDataMapper.deleteIdempotencyKeys(userId);
        accountDataMapper.deleteUserPluginSettings(userId);
        accountDataMapper.deleteRagEvalResults(userId);
        accountDataMapper.deleteRagEvalRuns(userId);
        accountDataMapper.deleteRagEvalCases(userId);

        authService.deleteUser(userId);
        // 入库 worker 可能仍在收尾；再清一次并落盘，避免注销后残留向量或 Redis 重启复活。
        vectorStore.clearUser(userId);
        vectorStore.persist();
    }

    private AccountExport buildExport(long userId) {
        UserSummary user = authService.me(userId);
        PluginSettingsVO pluginSettings = pluginSettingsService.get(userId);

        Map<Long, List<String>> tagsByArticle = accountDataMapper.findArticleTags(userId).stream()
                .collect(Collectors.groupingBy(
                        AccountExportRows.ArticleTagRow::getArticleId,
                        LinkedHashMap::new,
                        Collectors.mapping(AccountExportRows.ArticleTagRow::getName,
                                Collectors.toList())));
        Map<Long, List<String>> foldersByArticle = accountDataMapper.findArticleFolders(userId).stream()
                .collect(Collectors.groupingBy(
                        AccountExportRows.ArticleFolderRow::getArticleId,
                        LinkedHashMap::new,
                        Collectors.mapping(AccountExportRows.ArticleFolderRow::getFolderPath,
                                Collectors.toList())));

        List<AccountExport.Article> articles = accountDataMapper.findArticles(userId).stream()
                .map(row -> new AccountExport.Article(
                        id(row.getId()),
                        row.getTitle(),
                        row.getUrl(),
                        row.getDomain(),
                        row.getSummary(),
                        row.getContentText(),
                        row.getStatus(),
                        row.getWordCount(),
                        row.getTeamId() == null ? null : id(row.getTeamId()),
                        row.getCreatedAt(),
                        tagsByArticle.getOrDefault(row.getId(), List.of()),
                        foldersByArticle.getOrDefault(row.getId(), List.of())))
                .toList();

        Map<Long, List<AccountExportRows.CitationRow>> citationsByMessage =
                accountDataMapper.findCitations(userId).stream()
                        .collect(Collectors.groupingBy(
                                AccountExportRows.CitationRow::getMessageId,
                                LinkedHashMap::new,
                                Collectors.toList()));
        Map<Long, List<AccountExportRows.MessageRow>> messagesByConversation =
                accountDataMapper.findMessages(userId).stream()
                        .collect(Collectors.groupingBy(
                                AccountExportRows.MessageRow::getConversationId,
                                LinkedHashMap::new,
                                Collectors.toList()));

        List<AccountExport.Conversation> conversations = accountDataMapper.findConversations(userId)
                .stream()
                .map(row -> new AccountExport.Conversation(
                        id(row.getId()),
                        row.getTitle(),
                        row.getScopeType(),
                        row.getScopeId(),
                        row.getModel(),
                        row.getCreatedAt(),
                        messagesByConversation.getOrDefault(row.getId(), List.of()).stream()
                                .map(message -> new AccountExport.Message(
                                        id(message.getId()),
                                        message.getRole(),
                                        message.getContent(),
                                        message.getModel(),
                                        message.getStatus(),
                                        message.getCreatedAt(),
                                        citationsByMessage.getOrDefault(message.getId(), List.of())
                                                .stream()
                                                .map(citation -> new AccountExport.Citation(
                                                        id(citation.getArticleId()),
                                                        id(citation.getChunkId()),
                                                        citation.getRank(),
                                                        citation.getScore() == null
                                                                ? BigDecimal.ZERO : citation.getScore(),
                                                        citation.getQuote()))
                                                .toList()))
                                .toList()))
                .toList();

        List<AccountExport.Team> teams = accountDataMapper.findTeams(userId).stream()
                .map(row -> new AccountExport.Team(
                        id(row.getId()),
                        row.getName(),
                        row.getRole(),
                        row.getStatus(),
                        row.getJoinedAt()))
                .toList();

        List<AccountExport.File> files = accountDataMapper.findFiles(userId).stream()
                .map(row -> new AccountExport.File(
                        id(row.getId()),
                        row.getOriginalName(),
                        row.getMimeType(),
                        row.getSizeBytes(),
                        row.getSha256(),
                        row.getStatus(),
                        row.getCreatedAt()))
                .toList();

        AccountExport.Profile profile = new AccountExport.Profile(
                user.id(),
                user.email(),
                user.displayName(),
                user.avatarUrl(),
                user.status(),
                user.emailVerified(),
                user.createdAt(),
                usageService.quota(userId));

        return new AccountExport(
                LocalDateTime.now(ZoneOffset.UTC),
                profile,
                articles,
                conversations,
                teams,
                files,
                pluginSettings);
    }

    private void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        zip.putNextEntry(entry);
        zip.write(bytes);
        zip.closeEntry();
    }

    private String id(Long value) {
        return value == null ? null : String.valueOf(value);
    }
}
