package com.example.demo.admin;

/** 後台管理操作失敗 (Step 5f)。{@link Kind} 決定回給前端的 HTTP 狀態；訊息是給管理者看的中文說明。 */
public class AdminException extends RuntimeException {

    public enum Kind { INVALID, NOT_FOUND, CONFLICT, FORBIDDEN, UNAVAILABLE }

    private final Kind kind;

    public AdminException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public AdminException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
