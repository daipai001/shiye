package com.shiye.user.module.bookmark.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record BookmarkItemCollectRequest(
        @Size(max = 512) String title,
        @NotBlank @Size(max = 2_000_000) String content
) {
}
