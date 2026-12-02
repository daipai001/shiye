package com.shiye.user.module.bookmark.domain.vo;

public record BookmarkItemCollectResponse(
        String articleId,
        boolean duplicate
) {
}
