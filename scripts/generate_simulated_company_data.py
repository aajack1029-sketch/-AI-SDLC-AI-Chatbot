#!/usr/bin/env python3
"""Generate deterministic, project-scoped simulated company daily reports.

Output: demo/src/main/resources/Data/simulated_company_reports.json
The history runs from 2026-11-03 through 2026-12-09. The new hire starts on
2026-12-01; no reports are generated for that person before their start date.
"""
import json
import os
from collections import defaultdict
from datetime import date, timedelta

START, END = date(2026, 11, 3), date(2026, 12, 9)
NEW_HIRE_START = date(2026, 12, 1)
LABEL = "（AI 模擬資料）"

PROJECTS = {
    "PRJ-SDLC-CORE": "團隊核心開發專案",
    "PRJ-SEC-AUDIT": "資安稽核機密專案",
    "PRJ-INFRA-OPS": "基礎架構與維運專案",
    "PRJ-ANALYTICS": "數據分析專案",
}

# Each task is (project_id, name, priority, [(date, progress, blocker), ...]).
# Progress and blocker state persist between frames; completed work disappears
# from later reports. Each person has one primary project so historic IDs remain stable.
PEOPLE = [
    {
        "author_uid": "KhpSSyXk6fMygmvtYKspxI5Fvwz1",
        "author": "陳大明",
        "role": "前端與 RAG 工程師",
        "primary_project": "PRJ-SDLC-CORE",
        "leave": ["11-12"],
        "tasks": [
            ("PRJ-SDLC-CORE", "重構 React 儀表板圖表元件", "MEDIUM",
             [("11-03", 10, None), ("11-05", 30, None), ("11-10", 55, None), ("11-13", 80, None),
              ("11-17", 100, None)]),
            ("PRJ-SDLC-CORE", "整合 SSO 登入流程到前端管理介面", "HIGH",
             [("11-03", 25, None), ("11-13", 30, None),
              ("11-18", 35, "後端規格尚未確認，已在群組詢問兩次"),
              ("12-02", 50, None), ("12-09", 80, None)]),
            ("PRJ-SDLC-CORE", "建立 RAG 重排序結果與來源引用介面", "HIGH",
             [("11-18", 20, None), ("11-25", 45, None), ("12-03", 65, None), ("12-09", 85, None)]),
            ("PRJ-SDLC-CORE", "撰寫前端元件單元測試", "MEDIUM",
             [("11-18", 20, None), ("11-20", 45, None), ("11-25", 70, None), ("11-27", 85, None),
              ("12-09", 100, None)]),
        ],
    },
    {
        "author_uid": "h03g93AUWXMhp3BALOVHn8mct5n1",
        "author": "林小華",
        "role": "後端與資安工程師",
        "primary_project": "PRJ-SDLC-CORE",
        "leave": ["11-19"],
        "tasks": [
            ("PRJ-SDLC-CORE", "實作後端登入與 API 權限中介層", "HIGH",
             [("11-03", 20, None), ("11-10", 45, None), ("11-19", 60, None), ("12-02", 75, None),
              ("12-09", 85, None)]),
            ("PRJ-SDLC-CORE", "新增日報存取稽核事件", "MEDIUM",
             [("11-09", 10, None), ("11-17", 35, None), ("11-26", 65, None), ("12-09", 90, None)]),
            ("PRJ-SEC-AUDIT", "盤點跨專案 RBAC 權限邊界", "HIGH",
             [("11-03", 15, None), ("11-13", 30, None),
              ("11-27", 30, "等待安全審查資料"),
              ("12-02", 45, None), ("12-09", 70, None)]),
            ("PRJ-SEC-AUDIT", "驗證 PRJ-SEC-AUDIT 日報隔離", "HIGH",
             [("11-16", 20, None), ("11-25", 50, None), ("12-04", 75, None), ("12-09", 90, None)]),
            ("PRJ-SEC-AUDIT", "等待外部安全審查回覆", "HIGH",
             [("11-19", 20, "等待外部審查確認"),
              ("11-27", 25, "等待外部審查確認"),
              ("12-02", 25, "等待外部審查確認"),
              ("12-09", 25, "等待外部審查確認")]),
        ],
    },
    {
        "author_uid": "X8dZEok5sFYJpXPNJhuBG31Vw2y2",
        "author": "張威廉",
        "role": "資深維運與 CI/CD 工程師",
        "primary_project": "PRJ-INFRA-OPS",
        "leave": ["11-23"],
        "tasks": [
            ("PRJ-INFRA-OPS", "部署 Ollama 本機推論服務與資源監控", "HIGH",
             [("11-03", 10, None), ("11-10", 25, None), ("11-20", 50, None), ("12-04", 70, None),
              ("12-09", 85, None)]),
            ("PRJ-INFRA-OPS", "建置 GitHub MCP 與 CI/CD 自動化流程", "HIGH",
             [("11-05", 15, None), ("11-17", 40, None), ("11-27", 60, None), ("12-03", 80, None),
              ("12-09", 100, None)]),
            ("PRJ-INFRA-OPS", "建立 IT 支援工單自動分類流程", "MEDIUM",
             [("12-01", 10, None), ("12-05", 35, None), ("12-09", 65, None)]),
            ("PRJ-INFRA-OPS", "整理 Ollama 部署 Runbook", "MEDIUM",
             [("11-19", 30, None), ("11-27", 30, None), ("12-04", 30, None), ("12-09", 30, None)]),
        ],
    },
    {
        "author_uid": "XKYoODDqnJhqa0sRMr1QkOBVB7N2",
        "author": "李哲宇",
        "role": "資料工程與自動化評測工程師",
        "primary_project": "PRJ-ANALYTICS",
        "leave": ["11-16"],
        "tasks": [
            ("PRJ-SDLC-CORE", "建立共用日報資料匯入與正規化 Pipeline", "HIGH",
             [("11-03", 10, None), ("11-10", 30, None), ("11-20", 55, None), ("12-03", 75, None),
              ("12-09", 90, None)]),
            ("PRJ-ANALYTICS", "建立評測資料集與回歸腳本", "HIGH",
             [("11-03", 30, None), ("11-05", 55, None), ("11-09", 80, None), ("11-12", 100, None)]),
            ("PRJ-ANALYTICS", "整理評測資料集標註規則", "MEDIUM",
             [("11-17", 20, None), ("11-19", 50, None), ("11-23", 75, None), ("11-26", 90, None),
              ("12-09", 100, None)]),
            ("PRJ-ANALYTICS", "分析模型回應延遲與成功率", "MEDIUM",
             [("11-20", 15, None), ("11-27", 35, None), ("12-05", 60, None), ("12-09", 75, None)]),
        ],
    },
    {
        "author_uid": "7OHgzQZz3bRqND8hGXuSvSL1Kap1",
        "author": "黃雅婷",
        "role": "API 測試工程師（新進同仁）",
        "primary_project": "PRJ-SDLC-CORE",
        "start": NEW_HIRE_START,
        "leave": [],
        "tasks": [
            ("PRJ-SDLC-CORE", "熟悉團隊 Onboarding 與權限模型", "MEDIUM",
             [("12-01", 15, None), ("12-04", 35, None), ("12-09", 60, None)]),
            ("PRJ-SDLC-CORE", "建立 API 測試流程與回歸案例", "HIGH",
             [("12-01", 10, None), ("12-03", 25, None), ("12-08", 55, None), ("12-09", 65, None)]),
            ("PRJ-SDLC-CORE", "驗證新進帳號 Firebase 權限", "HIGH",
             [("12-02", 5, None), ("12-05", 25, None), ("12-09", 50, None)]),
        ],
    },
]


def d(text):
    month, day = map(int, text.split("-"))
    return date(2026, month, day)


def workdays(start):
    day = start
    while day <= END:
        if day.weekday() < 5:
            yield day
        day += timedelta(days=1)


def state_on(frames, day):
    keyed = [(d(frame[0]), frame[1], frame[2]) for frame in frames]
    if day < keyed[0][0]:
        return None
    last = None
    for frame in keyed:
        if frame[0] <= day:
            last = frame
    if any(frame[1] >= 100 and frame[0] < day for frame in keyed):
        return None
    return last


def build():
    base_reports = []
    additional_reports = []
    for person in PEOPLE:
        leave = {d(value) for value in person["leave"]}
        for day in workdays(person.get("start", START)):
            if day in leave:
                continue
            tasks_by_project = defaultdict(list)
            for project_id, name, priority, frames in person["tasks"]:
                state = state_on(frames, day)
                if state is None:
                    continue
                tasks_by_project[project_id].append({
                    "task_name": name,
                    "progress_percent": state[1],
                    "priority": priority,
                    "blocked": state[2] is not None,
                    "blocker_note": state[2],
                })
            if not tasks_by_project:
                continue

            primary = person["primary_project"]
            primary_id = primary if primary in tasks_by_project else sorted(tasks_by_project)[0]
            report_base = {
                "date": day.isoformat(),
                "author_uid": person["author_uid"],
                "author": person["author"],
                "role": person["role"],
                "role_access": "DEVELOPER",
            }
            base_reports.append({
                **report_base,
                "project_id": primary_id,
                "project": PROJECTS[primary_id] + LABEL,
                "tasks": tasks_by_project.pop(primary_id),
            })
            for project_id, tasks in sorted(tasks_by_project.items()):
                additional_reports.append({
                    **report_base,
                    "project_id": project_id,
                    "project": PROJECTS[project_id] + LABEL,
                    "tasks": tasks,
                })

    base_reports.sort(key=lambda report: (report["date"], report["author"]))
    additional_reports.sort(key=lambda report: (report["date"], report["author"], report["project_id"]))
    reports = []
    counters = defaultdict(int)
    for report in base_reports:
        counters[report["date"]] += 1
        report["report_id"] = "REP-SC-%s-%02d" % (
            report["date"].replace("-", ""), counters[report["date"]])
        reports.append(report)
    for report in additional_reports:
        counters[report["date"]] += 1
        report["report_id"] = "REP-SC-%s-%02d" % (
            report["date"].replace("-", ""), counters[report["date"]])
        reports.append(report)
    reports.sort(key=lambda report: (report["date"], report["report_id"]))
    return reports


if __name__ == "__main__":
    root = os.path.dirname(os.path.abspath(__file__))
    output = os.path.join(root, "..", "demo", "src", "main", "resources", "Data",
                          "simulated_company_reports.json")
    data = build()
    with open(output, "w", encoding="utf-8") as handle:
        json.dump(data, handle, ensure_ascii=False, indent=2)
        handle.write("\n")
    print("wrote", os.path.normpath(output), len(data), "reports,",
          sum(len(report["tasks"]) for report in data), "task rows")
