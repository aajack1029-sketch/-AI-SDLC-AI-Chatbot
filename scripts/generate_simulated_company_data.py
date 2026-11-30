#!/usr/bin/env python3
"""產生「AI 模擬公司日報資料」(Step 5b)。

輸出：demo/src/main/resources/Data/simulated_company_reports.json
  - 5 位同仁、2026-11-03 ～ 2026-11-27 每個工作日一份日報 (請假日除外)。
  - 每位同仁有幾條「任務時間線」：正常推進、完成、一天就做完、停滯、卡關、卡關後解除、目前卡關但進度正常。
  - 全部是模擬資料，專案名稱都標示「（AI 模擬資料）」。

用法：python3 scripts/generate_simulated_company_data.py
結果是固定的 (沒有亂數)；要調整情境就改下面的 PEOPLE，再重新執行並把產生的 JSON 一起提交。
"""
import json
import os
from datetime import date, timedelta

START, END = date(2026, 11, 3), date(2026, 11, 27)
LABEL = "（AI 模擬資料）"


def d(text):
    return date(2026, int(text[:2]), int(text[3:]))


# 每條任務：(名稱, 優先度, [(日期, 進度, 卡關說明或 None), ...])
# 關鍵影格之間「維持前一個進度」(日報每天都會列出進行中的任務)，進度到 100 的那天是最後一次出現。
PEOPLE = [
    {
        "author": "陳大明", "role": "高級前端工程師", "project": "X專案 (內部管理系統)", "leave": ["11-12"],
        "tasks": [
            ("整合 SSO 登入流程到前端管理介面", "HIGH", [("11-03", 25, None), ("11-05", 30, None), ("11-13", 30, None),
                                                    ("11-18", 35, "後端規格尚未確認，已在群組詢問兩次")]),
            ("重構儀表板圖表元件", "MEDIUM", [("11-03", 10, None), ("11-05", 30, None), ("11-10", 55, None),
                                           ("11-13", 80, None), ("11-17", 100, None)]),
            ("修正報表頁面欄位對齊問題", "LOW", [("11-04", 100, None)]),
            ("撰寫前端元件單元測試", "MEDIUM", [("11-18", 20, None), ("11-20", 45, None), ("11-25", 70, None),
                                             ("11-27", 85, None)]),
        ],
    },
    {
        "author": "林小華", "role": "雲端架構工程師", "project": "雲端基建與維運", "leave": ["11-19"],
        "tasks": [
            ("調整 Qdrant 每日備份排程與保留週期", "HIGH", [("11-04", 20, None), ("11-17", 25, None)]),
            ("建置測試機 Docker Compose 範本", "MEDIUM", [("11-03", 40, None), ("11-06", 75, None), ("11-10", 100, None)]),
            ("評估 GCP 費用最佳化方案", "MEDIUM", [("11-11", 15, None), ("11-16", 40, None), ("11-20", 60, None),
                                              ("11-24", 80, None), ("11-27", 90, None)]),
            ("更新防火牆規則文件", "LOW", [("11-18", 100, None)]),
        ],
    },
    {
        "author": "張威廉", "role": "後端工程師", "project": "Y專案 (API Gateway)", "leave": ["11-23"],
        "tasks": [
            ("實作速率限制功能", "HIGH", [("11-03", 20, None), ("11-05", 45, None), ("11-09", 70, None), ("11-12", 100, None)]),
            ("設計績效摘要 API 分頁", "MEDIUM", [("11-10", 15, None), ("11-13", 40, None), ("11-17", 65, None),
                                            ("11-20", 90, None), ("11-24", 100, None)]),
            ("串接外部驗證服務", "HIGH", [("11-16", 20, None), ("11-17", 40, "等待對方提供沙盒金鑰"),
                                      ("11-19", 60, None), ("11-24", 85, None), ("11-26", 100, None)]),
            ("整理 API 文件", "LOW", [("11-13", 20, None), ("11-18", 45, None), ("11-20", 60, None),
                                   ("11-25", 70, None), ("11-27", 70, "等待資安審閱意見")]),
        ],
    },
    {
        "author": "黃雅婷", "role": "資安工程師", "project": "DevSecOps 治理", "leave": ["11-04", "11-27"],
        "tasks": [
            ("持續追蹤滲透測試報告的修補項目", "HIGH", [("11-05", 50, None), ("11-19", 55, "高風險弱點仍未排入開發排程")]),
            ("審查 Firebase 權限設定", "MEDIUM", [("11-03", 30, None), ("11-06", 60, None), ("11-11", 100, None)]),
            ("更新資安合規檢核表", "LOW", [("11-17", 40, None), ("11-20", 80, None), ("11-26", 100, None)]),
        ],
    },
    {
        "author": "李哲宇", "role": "AI / Data 工程師", "project": "LLM & RAG 引擎", "leave": ["11-16"],
        "tasks": [
            ("調校 Embedding 切塊策略", "HIGH", [("11-04", 40, None), ("11-18", 45, None)]),
            ("建立 RAG 評測腳本", "HIGH", [("11-03", 30, None), ("11-05", 55, None), ("11-09", 80, None), ("11-12", 100, None)]),
            ("整理評測資料集標註規則", "MEDIUM", [("11-17", 20, None), ("11-19", 50, None), ("11-23", 75, None),
                                              ("11-26", 90, None)]),
            ("比較兩種提示詞版本的回答品質", "LOW", [("11-20", 100, None)]),
        ],
    },
]


def workdays():
    day = START
    while day <= END:
        if day.weekday() < 5:
            yield day
        day += timedelta(days=1)


def state_on(frames, day):
    """關鍵影格之間維持前一個進度；第一個影格之前、或進度已到 100 之後都不出現。"""
    keyed = [(d(f[0]), f[1], f[2]) for f in frames]
    if day < keyed[0][0]:
        return None
    last = None
    for frame in keyed:
        if frame[0] <= day:
            last = frame
    if any(f[1] >= 100 and f[0] < day for f in keyed):
        return None
    return last


def build():
    reports = []
    for person in PEOPLE:
        leave = {d(x) for x in person["leave"]}
        for day in workdays():
            if day in leave:
                continue
            tasks = []
            for name, priority, frames in person["tasks"]:
                state = state_on(frames, day)
                if state is None:
                    continue
                tasks.append({
                    "task_name": name,
                    "progress_percent": state[1],
                    "priority": priority,
                    "blocked": state[2] is not None,
                    "blocker_note": state[2],
                })
            if tasks:
                reports.append({
                    "report_id": "", "date": day.isoformat(), "author": person["author"],
                    "role": person["role"], "role_access": "DEVELOPER",
                    "project": person["project"] + LABEL, "tasks": tasks,
                })
    reports.sort(key=lambda r: (r["date"], r["author"]))
    counter = {}
    for report in reports:
        counter[report["date"]] = counter.get(report["date"], 0) + 1
        report["report_id"] = "REP-SC-%s-%02d" % (report["date"].replace("-", ""), counter[report["date"]])
    return reports


if __name__ == "__main__":
    out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "demo", "src", "main", "resources",
                       "Data", "simulated_company_reports.json")
    data = build()
    with open(out, "w", encoding="utf-8") as handle:
        json.dump(data, handle, ensure_ascii=False, indent=2)
        handle.write("\n")
    print("wrote", os.path.normpath(out), len(data), "reports,", sum(len(r["tasks"]) for r in data), "task rows")
