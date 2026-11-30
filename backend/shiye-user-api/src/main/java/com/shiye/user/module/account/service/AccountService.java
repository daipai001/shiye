package com.shiye.user.module.account.service;

import com.shiye.user.module.account.domain.dto.AccountDeleteRequest;

import java.io.OutputStream;

public interface AccountService {

    void export(long userId, OutputStream outputStream);

    void delete(long userId, AccountDeleteRequest request);
}
