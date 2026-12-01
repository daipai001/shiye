package com.shiye.user.module.auth.service;

/**
 * 邮件发送失败。调用方决定是否阻断主流程。
 */
public class MailDeliveryException extends RuntimeException {

    public MailDeliveryException(String message) {
        super(message);
    }

    public MailDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
