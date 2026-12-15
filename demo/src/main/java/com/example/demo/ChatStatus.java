package com.example.demo;

public enum ChatStatus {
    SUCCESS,
    GUARDRAIL_BLOCKED,
    RBAC_DENIED,
    /** 主管查詢日報但資料庫中沒有符合的紀錄（不是權限問題）。員工維持 RBAC_DENIED 的模糊說法，避免透露資料是否存在。 */
    NO_DATA,
    VALIDATION_ERROR,
    ERROR
}
