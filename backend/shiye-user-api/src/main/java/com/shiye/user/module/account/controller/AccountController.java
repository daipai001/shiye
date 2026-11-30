package com.shiye.user.module.account.controller;

import com.shiye.common.api.Result;
import com.shiye.user.common.security.UserContext;
import com.shiye.user.module.account.domain.dto.AccountDeleteRequest;
import com.shiye.user.module.account.service.AccountService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneOffset;

@RestController
@RequestMapping("/api/v1/account")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @GetMapping("/export")
    public void export(HttpServletResponse response) throws IOException {
        long userId = UserContext.requireUserId();
        String filename = "shiye-export-" + LocalDate.now(ZoneOffset.UTC) + ".zip";
        response.setContentType("application/zip");
        response.setCharacterEncoding("UTF-8");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"" + filename + "\"");
        accountService.export(userId, response.getOutputStream());
        response.flushBuffer();
    }

    @PostMapping("/delete")
    public Result<Void> delete(@Valid @RequestBody AccountDeleteRequest request) {
        accountService.delete(UserContext.requireUserId(), request);
        return Result.ok();
    }
}
