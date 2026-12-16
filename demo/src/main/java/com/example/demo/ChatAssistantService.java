package com.example.demo;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.example.demo.alerts.AlertChatHandler;
import com.example.demo.analytics.AnalyticsChatHandler;
import com.example.demo.analytics.AnalyticsIntentRules;
import com.example.demo.analytics.PerformanceChatHandler;
import com.example.demo.actions.ActionCard;
import com.example.demo.actions.ActionShareHandler;
import com.example.demo.actions.ActionShareRules;
import com.example.demo.itsupport.ItTicketHandler;
import com.example.demo.tools.HandoverIssueHandler;
import com.example.demo.itsupport.ItTicketRules;
import com.example.demo.onboarding.OnboardingFlowHandler;
import com.example.demo.onboarding.OnboardingFlowRules;
import com.example.demo.onboarding.StartDateApprovalHandler;
import com.example.demo.onboarding.StartDateRules;
import com.example.demo.onboarding.OnboardingIntentRules;
import com.example.demo.onboarding.OnboardingKnowledgeService;
import com.example.demo.report.AuthorResolver;
import com.example.demo.report.DailyReportSqlRepository;
import com.example.demo.report.DelegatedHandoverSummary;
import com.example.demo.report.HandoverChatHandler;
import com.example.demo.report.HandoverIntentRules;
import com.example.demo.security.InputSanitizer;
import com.example.demo.tools.SdLcActionTools;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.time.format.DateTimeFormatter;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class ChatAssistantService {

    private static final Logger LOG = LoggerFactory.getLogger(ChatAssistantService.class);
    private static final Pattern SOURCE_ID_PATTERN =
            Pattern.compile("\\b(?:REP|DOC)-[A-Z0-9]+(?:-[A-Z0-9]+)*\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern PROJECT_ID_PATTERN =
            Pattern.compile("\\bPRJ-[A-Z0-9][A-Z0-9_-]*\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern QUOTED_PERSON_PATTERN =
            Pattern.compile("[「『“\"]([\\p{IsHan}]{2,4})[」』”\"]");
    private static final String NO_AUTHOR_MAPPING = "__NO_AUTHOR_MAPPING__";
    private static final String HANDOVER_OFFER = "是否需要為您自動建立一張 GitHub 交接 Issue？";
    private final java.util.Set<String> handoverOffered = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static final String HANDOVER_TOOL_GUIDANCE = PromptLibrary.load("handover-tool-guidance");

    private final ChatClient chatClient;
    private final ChatClient rerankerChatClient;
    private boolean rerankByScore;
    private final SdLcActionTools sdLcActionTools;
    private final ChatMemory chatMemory;
    private final IntentClassifier intentClassifier;
    private final InputSanitizer inputSanitizer;
    private final VectorStore knowledgeDocsVectorStore;
    private final VectorStore dailyReportsVectorStore;
    private final VectorStore githubEventsVectorStore;
    private HandoverChatHandler handoverChatHandler;
    private AuthorResolver authorResolver;
    private DailyReportSqlRepository dailyReportRepository;
    private OnboardingKnowledgeService onboardingKnowledgeService;
    private OnboardingFlowHandler onboardingFlowHandler;
    private ItTicketHandler itTicketHandler;
    private HandoverIssueHandler handoverIssueHandler;
    private ActionShareHandler actionShareHandler;
    private StartDateApprovalHandler startDateApprovalHandler;
    private AnalyticsChatHandler analyticsChatHandler;
    private PerformanceChatHandler performanceChatHandler;
    private AlertChatHandler alertChatHandler;

    public ChatAssistantService(
            ChatClient.Builder chatClientBuilder,
            ChatMemory chatMemory,
            IntentClassifier intentClassifier,
            InputSanitizer inputSanitizer,
            @Qualifier("knowledgeDocsVectorStore") VectorStore knowledgeDocsVectorStore,
            @Qualifier("dailyReportsVectorStore") VectorStore dailyReportsVectorStore,
            @Qualifier("githubEventsVectorStore") VectorStore githubEventsVectorStore,
            SdLcActionTools sdLcActionTools) {
        this.rerankerChatClient = chatClientBuilder.clone().build();
        this.chatClient = chatClientBuilder
                .defaultAdvisors(MessageChatMemoryAdvisor.builder(chatMemory).build(), new GeminiDiagnosticsAdvisor())
                .build();
        this.sdLcActionTools = sdLcActionTools;
        this.chatMemory = chatMemory;
        this.intentClassifier = intentClassifier;
        this.inputSanitizer = inputSanitizer;
        this.knowledgeDocsVectorStore = knowledgeDocsVectorStore;
        this.dailyReportsVectorStore = dailyReportsVectorStore;
        this.githubEventsVectorStore = githubEventsVectorStore;
    }

    /** 交接摘要由 SQL 統計；沒有注入時 (例如單元測試) 會退回一般日報檢索。 */
    @Autowired(required = false)
    public void setHandoverChatHandler(HandoverChatHandler handoverChatHandler) {
        this.handoverChatHandler = handoverChatHandler;
    }

    /**
     * 注入後，員工 (DEVELOPER) 的日報檢索只會比對「自己」的日報。
     * 單元測試沒有注入時維持原本只依角色篩選的行為。
     */
    @Autowired(required = false)
    public void setAuthorResolver(AuthorResolver authorResolver) {
        this.authorResolver = authorResolver;
    }

    /** 注入後，員工查詢其他同仁時會導向受限的代理交接流程；沒有處理器時拒絕查詢。 */
    @Autowired(required = false)
    public void setDailyReportRepository(DailyReportSqlRepository dailyReportRepository) {
        this.dailyReportRepository = dailyReportRepository;
    }

    /** 新人導引與公司政策由專屬的 Qdrant collection 回答；沒有注入時退回一般對話。 */
    @Autowired(required = false)
    public void setOnboardingKnowledgeService(OnboardingKnowledgeService onboardingKnowledgeService) {
        this.onboardingKnowledgeService = onboardingKnowledgeService;
    }

    /** 新人導引的操作指令 (查進度、標記完成、Mentor)；沒有注入時退回一般對話。 */
    @Autowired(required = false)
    public void setOnboardingFlowHandler(OnboardingFlowHandler onboardingFlowHandler) {
        this.onboardingFlowHandler = onboardingFlowHandler;
    }

    /** IT 工單 (先給草稿、確認後才建立)；沒有注入時退回一般對話。 */
    @Autowired(required = false)
    public void setItTicketHandler(ItTicketHandler itTicketHandler) {
        this.itTicketHandler = itTicketHandler;
    }

    /** 交接 GitHub Issue 的確認流程 (Step 5g)：LLM 只能提出草稿，建立要等使用者在卡片確認。 */
    @Autowired(required = false)
    public void setHandoverIssueHandler(HandoverIssueHandler handoverIssueHandler) {
        this.handoverIssueHandler = handoverIssueHandler;
    }

    /** 主管核准新人到職日的確認流程 (Step 5c)。 */
    @Autowired(required = false)
    public void setStartDateApprovalHandler(StartDateApprovalHandler startDateApprovalHandler) {
        this.startDateApprovalHandler = startDateApprovalHandler;
    }

    /** 「把我的操作紀錄分享給主管」的確認流程 (Step 5a-2)。 */
    @Autowired(required = false)
    public void setActionShareHandler(ActionShareHandler actionShareHandler) {
        this.actionShareHandler = actionShareHandler;
    }

    /** 停滯任務分析 (事實全由 SQL 規則計算)；沒有注入時退回日報查詢。 */
    @Autowired(required = false)
    public void setAnalyticsChatHandler(AnalyticsChatHandler analyticsChatHandler) {
        this.analyticsChatHandler = analyticsChatHandler;
    }

    /** 每週進度與績效指標 (事實全由 SQL 計算)；沒有注入時退回一般流程。 */
    @Autowired(required = false)
    public void setPerformanceChatHandler(PerformanceChatHandler performanceChatHandler) {
        this.performanceChatHandler = performanceChatHandler;
    }

    /** 目前有哪些停滯提醒 (只讀)；沒有注入時退回一般流程。 */
    @Autowired(required = false)
    public void setAlertChatHandler(AlertChatHandler alertChatHandler) {
        this.alertChatHandler = alertChatHandler;
    }

    public String askAssistant(String userQuery, String userRole) {
        return respond(userQuery, userRole).answer();
    }

    public String askAssistant(String conversationId, String userQuery, String userRole) {
        return respond(conversationId, userQuery, userRole).answer();
    }

    public ChatResult respond(String userQuery, String userRole) {
        return respond(UUID.randomUUID().toString(), userQuery, userRole, null);
    }

    public ChatResult respond(String conversationId, String userQuery, String userRole) {
        return respond(conversationId, userQuery, userRole, null);
    }

    public ChatResult respondForUser(
            String userId, String conversationId, String userQuery, String userRole) {
        return respond(scopedConversationId(userId, conversationId), userQuery, userRole, null);
    }

    public ChatResult respondForUser(
            String userId,
            String conversationId,
            String userQuery,
            String userRole,
            GitHubEventFilters githubFilters) {
        return respond(scopedConversationId(userId, conversationId), userQuery, userRole, githubFilters);
    }

    public ChatResult respond(String userQuery, String userRole, GitHubEventFilters githubFilters) {
        return respond(UUID.randomUUID().toString(), userQuery, userRole, githubFilters);
    }

    public ChatResult respond(
            String conversationId, String userQuery, String userRole, GitHubEventFilters githubFilters) {
        ChatResult result = respondInternal(conversationId, userQuery, userRole, githubFilters);
        return attachHandoverCard(result);
    }

    /** 這一輪若 LLM 提出了交接 Issue 草稿，附上確認卡片 (真正建立要等使用者按確認)。 */
    private ChatResult attachHandoverCard(ChatResult result) {
        if (handoverIssueHandler == null || result == null || result.action() != null) {
            return result;
        }
        ActionCard card = handoverIssueHandler.consumeNewCard();
        if (card == null) {
            return result;
        }
        return new ChatResult(
                result.intents(), result.answer(), result.references(), result.status(), card,
                result.progressTrend());
    }

    private ChatResult respondInternal(
            String conversationId, String userQuery, String userRole, GitHubEventFilters githubFilters) {
        if (inputSanitizer.containsPromptInjection(userQuery)) {
            return new ChatResult(IntentCategory.GENERAL_CHAT,
                    "【安全警告】您的輸入包含敏感指令或未授權的 Prompt 操作，系統已攔截請求。",
                    ChatStatus.GUARDRAIL_BLOCKED);
        }

        if (githubFilters != null) {
            return respondToFilteredGitHubEvents(conversationId, userQuery, userRole, githubFilters);
        }

        if (actionShareHandler != null && isActionShareTurn(conversationId, userQuery)) {
            ActionShareHandler.Reply reply = actionShareHandler.handle(conversationId, userQuery);
            rememberTurn(conversationId, userQuery, reply.answer());
            return new ChatResult(List.of(IntentCategory.ACTION_LOG_SHARE), reply.answer(), List.of(),
                    reply.status(), reply.card());
        }

        if (startDateApprovalHandler != null && isStartDateTurn(conversationId, userQuery)) {
            StartDateApprovalHandler.Reply reply = startDateApprovalHandler.handle(conversationId, userQuery);
            rememberTurn(conversationId, userQuery, reply.answer());
            return new ChatResult(List.of(IntentCategory.ONBOARDING_START_DATE), reply.answer(), List.of(),
                    reply.status(), reply.card());
        }

        if (itTicketHandler != null
                && (ItTicketRules.isRequest(userQuery)
                    || (itTicketHandler.hasPendingDraft(conversationId)
                        && (ItTicketRules.isConfirmation(userQuery) || ItTicketRules.isCancellation(userQuery))))) {
            ItTicketHandler.Reply reply = itTicketHandler.handle(conversationId, userQuery);
            rememberTurn(conversationId, userQuery, reply.answer());
            return new ChatResult(List.of(IntentCategory.IT_SUPPORT_TICKET), reply.answer(), List.of(),
                    reply.status(), reply.card());
        }

        if (handoverIssueHandler != null && handoverIssueHandler.isTurn(userQuery,
                itTicketHandler != null && itTicketHandler.hasPendingDraft(conversationId))) {
            HandoverIssueHandler.Reply reply = handoverIssueHandler.handle(userQuery);
            rememberTurn(conversationId, userQuery, reply.answer());
            return new ChatResult(List.of(IntentCategory.GENERAL_CHAT), reply.answer(), List.of(), reply.status());
        }

        boolean trendRequest = performanceChatHandler != null && AnalyticsIntentRules.isTrendRequest(userQuery);
        List<IntentCategory> intents = DailyStatusIntentRules.isTeamDailyStatusRequest(userQuery) && !trendRequest
                ? List.of(IntentCategory.DAILY_STATUS)
                : HandoverIntentRules.isHandoverSummaryRequest(userQuery)
                    || ("DEVELOPER".equalsIgnoreCase(userRole)
                        && dailyReportRepository != null
                        && HandoverIntentRules.isColleagueStatusRequest(
                                userQuery, dailyReportRepository.findAuthors()))
                ? List.of(IntentCategory.HANDOVER_SUMMARY)
                : alertChatHandler != null && AlertChatHandler.isAlertRequest(userQuery)
                ? List.of(IntentCategory.ALERT_LIST)
                : analyticsChatHandler != null && AnalyticsIntentRules.isStagnationRequest(userQuery)
                ? List.of(IntentCategory.ANALYTICS_STAGNATION)
                : performanceChatHandler != null && AnalyticsIntentRules.isTrendRequest(userQuery)
                ? List.of(IntentCategory.ANALYTICS_TREND)
                : dailyReportRepository != null
                    && DailyStatusIntentRules.isPersonDayProgressRequest(
                            userQuery, dailyReportRepository.findAuthors(), LocalDate.now())
                ? List.of(IntentCategory.DAILY_STATUS)
                : OnboardingFlowRules.parse(userQuery).isPresent()
                ? List.of(IntentCategory.ONBOARDING_FLOW)
                : OnboardingIntentRules.isOnboardingRequest(userQuery)
                ? List.of(IntentCategory.ONBOARDING_GUIDE)
                : RequestMetrics.time("classify", () -> intentClassifier.classify(userQuery));
        if (isAwaitingHandoverConfirmation(conversationId)
                && !intents.contains(IntentCategory.GENERAL_CHAT)) {
            intents = List.of(IntentCategory.GENERAL_CHAT);
        }
        String unknownAuthor = intents.equals(List.of(IntentCategory.DAILY_STATUS))
                ? unknownQuotedAuthor(userQuery) : null;
        if (unknownAuthor != null) {
            String noResults = "在部門日報資料庫中查無「%s」此同仁的紀錄，無法提供相關日報資訊。"
                    .formatted(unknownAuthor);
            rememberTurn(conversationId, userQuery, noResults);
            return new ChatResult(intents, noResults, List.of(), ChatStatus.SUCCESS);
        }
        if (isPrivilegedRole(userRole) && !trendRequest && DailyStatusIntentRules.isTeamProgressRequest(userQuery)) {
            if (dailyReportRepository == null) {
                throw new IllegalStateException("Daily report SQL repository is required for team progress summaries.");
            }
            ChatResult result = summarizeLatestTeamProgress();
            rememberTurn(conversationId, userQuery, result.answer());
            return result;
        }
        if (intents.contains(IntentCategory.HANDOVER_SUMMARY)) {
            if (handoverChatHandler == null) {
                intents = List.of(IntentCategory.DAILY_STATUS);
            } else {
                HandoverChatHandler.Reply reply = handoverChatHandler.handle(userQuery, userRole);
                rememberTurn(conversationId, userQuery, reply.answer());
                return new ChatResult(
                        List.of(IntentCategory.HANDOVER_SUMMARY), reply.answer(), List.of(), reply.status(),
                        null, reply.progressTrend());
            }
        }
        if (intents.contains(IntentCategory.ALERT_LIST) && alertChatHandler != null) {
            AlertChatHandler.Reply reply = alertChatHandler.handle(userQuery, userRole);
            rememberTurn(conversationId, userQuery, reply.answer());
            return new ChatResult(List.of(IntentCategory.ALERT_LIST), reply.answer(), reply.status());
        }
        if (intents.contains(IntentCategory.ANALYTICS_TREND) && performanceChatHandler != null) {
            PerformanceChatHandler.Reply reply = performanceChatHandler.handle(userQuery, userRole);
            rememberTurn(conversationId, userQuery, reply.answer());
            return new ChatResult(List.of(IntentCategory.ANALYTICS_TREND), reply.answer(), reply.status());
        }
        if (intents.contains(IntentCategory.ANALYTICS_STAGNATION) && analyticsChatHandler != null) {
            AnalyticsChatHandler.Reply reply = analyticsChatHandler.handle(userQuery, userRole);
            rememberTurn(conversationId, userQuery, reply.answer());
            return new ChatResult(List.of(IntentCategory.ANALYTICS_STAGNATION), reply.answer(), reply.status());
        }
        if (intents.contains(IntentCategory.ONBOARDING_FLOW)) {
            if (onboardingFlowHandler == null) {
                intents = List.of(IntentCategory.GENERAL_CHAT);
            } else {
                OnboardingFlowHandler.Reply reply = onboardingFlowHandler.handle(userQuery);
                rememberTurn(conversationId, userQuery, reply.answer());
                return new ChatResult(
                        List.of(IntentCategory.ONBOARDING_FLOW), reply.answer(), reply.status());
            }
        }
        if (intents.contains(IntentCategory.ONBOARDING_GUIDE)) {
            if (onboardingKnowledgeService == null) {
                intents = List.of(IntentCategory.GENERAL_CHAT);
            } else {
                return respondToOnboarding(conversationId, userQuery, userRole);
            }
        }
        if (intents.contains(IntentCategory.GENERAL_CHAT)) {
            RequestMetrics.count("gemini.chat");
            return new ChatResult(intents, ModelText.join(RequestMetrics.time("llm_answer", () -> chatClient.prompt()
                    .system(PromptLibrary.load("general-chat-system").formatted(
                            userRole != null ? userRole : "一般員工", HANDOVER_TOOL_GUIDANCE))
                    .user(userQuery)
                    .advisors(advisorSpec ->
                            advisorSpec.param(ChatMemory.CONVERSATION_ID, conversationId))
                    .tools(sdLcActionTools)
                    .call()
                    .chatResponse())));
        }

        if (intents.contains(IntentCategory.DAILY_STATUS)
                && "DEVELOPER".equalsIgnoreCase(userRole)
                && asksAboutAnotherColleague(userQuery)) {
            if (handoverChatHandler != null) {
                HandoverChatHandler.Reply reply = handoverChatHandler.handle(userQuery, userRole);
                rememberTurn(conversationId, userQuery, reply.answer());
                return new ChatResult(intents, reply.answer(), List.of(), reply.status());
            }
            String denied = "在您的權限範圍內無法查看其他同仁的日報，員工只能查詢自己的日報。"
                    + "如果需要其他同仁的進度，請直接詢問該同仁或主管。";
            rememberTurn(conversationId, userQuery, denied);
            return new ChatResult(intents, denied, List.of(), ChatStatus.RBAC_DENIED);
        }

        if (intents.equals(List.of(IntentCategory.DAILY_STATUS))
                && "DEVELOPER".equalsIgnoreCase(userRole)
                && requestsManagerRestrictedReport(userQuery)
                && hasManagerOnlyDailyReportMatch(userQuery)) {
            String restricted = "在您的權限範圍內未找到相關紀錄，或該資料需更高層級權限存取。";
            rememberTurn(conversationId, userQuery, restricted);
            return new ChatResult(
                    intents, restricted, List.of(), ChatStatus.RBAC_DENIED);
        }

        SearchRequest searchRequest = SearchRequest.builder()
                .query(userQuery)
                .topK(3)
                .similarityThreshold(0.2)
                .build();

        SearchRequest dailyReportsSearchRequest = buildDailyReportsSearchRequest(userQuery, userRole);
        ContextResult context = buildContext(intents, searchRequest, dailyReportsSearchRequest, userRole);
        if (context.text().isBlank()) {
            boolean dailyReportsOnly = intents.contains(IntentCategory.DAILY_STATUS)
                    && !intents.contains(IntentCategory.ENVIRONMENT_DOC)
                    && !intents.contains(IntentCategory.GITHUB_SDLC);
            // 主管看得到所有層級的日報，查不到就是真的沒有資料，直接說明（NO_DATA）；
            // 員工維持模糊說法與 RBAC_DENIED，避免透露「有資料但你看不到」或「沒有這筆資料」。
            if (dailyReportsOnly && "MANAGER".equalsIgnoreCase(userRole)) {
                String noData = "資料庫中查無符合條件的日報紀錄，請確認日期、人名或專案名稱是否正確。";
                rememberTurn(conversationId, userQuery, noData);
                return new ChatResult(intents, noData, List.of(), ChatStatus.NO_DATA);
            }
            String noResults = intents.contains(IntentCategory.ENVIRONMENT_DOC)
                    ? "在權威知識文件中未找到與您的問題相關的紀錄。"
                    : intents.contains(IntentCategory.GITHUB_SDLC)
                    ? "在 GitHub 紀錄中未找到與您的問題相關的資料。"
                    : "在您的權限範圍內未找到相關紀錄。";
            rememberTurn(conversationId, userQuery, noResults);
            return new ChatResult(intents, noResults,
                    dailyReportsOnly ? ChatStatus.RBAC_DENIED : ChatStatus.SUCCESS);
        }

        String instructions = PromptLibrary.load("rag-instructions");
        String answer = generateAnswer(conversationId, userQuery, userRole, instructions, context.text());
        List<ChatSource> citedSources = answer != null && answer.trim().equals("在您的權限範圍內未找到相關紀錄。")
                ? List.of()
                : citedSources(answer, context.sources());
        answer = offerHandoverIssue(conversationId, answer, !citedSources.isEmpty());
        return new ChatResult(intents, answer, citedSources);
    }

    private ChatResult respondToOnboarding(
            String conversationId, String userQuery, String userRole) {
        List<IntentCategory> intents = List.of(IntentCategory.ONBOARDING_GUIDE);
        OnboardingKnowledgeService.Retrieval retrieval = onboardingKnowledgeService.retrieve(userQuery);
        if (retrieval.isEmpty()) {
            String noResults = "在新人導引與公司政策文件中未找到相關內容，建議直接詢問你的 Mentor 或部門窗口。";
            rememberTurn(conversationId, userQuery, noResults);
            return new ChatResult(intents, noResults);
        }
        String instructions = PromptLibrary.load("onboarding-instructions");
        String answer = generateAnswer(conversationId, userQuery, userRole, instructions, retrieval.contextText());
        List<ChatSource> sources = retrieval.sources().stream()
                .map(source -> new ChatSource(source.label(), source.reference(), null))
                .toList();
        return new ChatResult(intents, answer, citedSources(answer, sources));
    }

    private ChatResult respondToFilteredGitHubEvents(
            String conversationId, String userQuery, String userRole, GitHubEventFilters filters) {
        List<IntentCategory> intents = List.of(IntentCategory.GITHUB_SDLC);
        SearchRequest searchRequest = buildGitHubSearchRequest(userQuery, filters);
        StringBuilder context = new StringBuilder();
        List<ChatSource> sources = new ArrayList<>();
        appendDocuments(context, sources, "GitHub SDLC 事件",
                search(githubEventsVectorStore, searchRequest));
        if (context.isEmpty()) {
            String noResults = "GitHub SDLC 事件中沒有符合所提供篩選條件的資料。";
            rememberTurn(conversationId, userQuery, noResults);
            return new ChatResult(intents, noResults);
        }
        String instructions = PromptLibrary.load("github-filtered-instructions");
        String answer = generateAnswer(
                conversationId, userQuery, userRole, instructions, context.toString());
        return new ChatResult(intents, answer, citedSources(answer, sources));
    }

    private List<ChatSource> citedSources(String answer, List<ChatSource> candidates) {
        if (!StringUtils.hasText(answer)) {
            return List.of();
        }
        String normalizedAnswer = answer.toLowerCase(Locale.ROOT);
        return candidates.stream()
                .filter(source -> containsReference(normalizedAnswer, source))
                .distinct()
                .toList();
    }

    private boolean containsReference(String normalizedAnswer, ChatSource source) {
        if (containsIgnoreCase(normalizedAnswer, source.reference())
                || containsIgnoreCase(normalizedAnswer, source.url())) {
            return true;
        }
        if (!StringUtils.hasText(source.reference())) {
            return false;
        }
        Matcher matcher = SOURCE_ID_PATTERN.matcher(source.reference());
        return matcher.find()
                && normalizedAnswer.contains(matcher.group().toLowerCase(Locale.ROOT));
    }

    private boolean containsIgnoreCase(String normalizedAnswer, String candidate) {
        return StringUtils.hasText(candidate)
                && normalizedAnswer.contains(candidate.toLowerCase(Locale.ROOT));
    }

    private ContextResult buildContext(
            List<IntentCategory> intents,
            SearchRequest searchRequest,
            SearchRequest dailyReportsSearchRequest,
            String userRole) {
        StringBuilder context = new StringBuilder();
        List<ChatSource> sources = new ArrayList<>();
        boolean githubQuestion = intents.contains(IntentCategory.GITHUB_SDLC);
        if (githubQuestion || intents.contains(IntentCategory.ENVIRONMENT_DOC)) {
            appendDocuments(context, sources, "權威知識庫文件",
                    filterKnowledgeDocumentsByProject(
                            searchRequest.getQuery(),
                            hybridSearch(knowledgeDocsVectorStore,
                                    knowledgeDocsSearchRequest(searchRequest, userRole))));
        }
        if (githubQuestion || intents.contains(IntentCategory.DAILY_STATUS)) {
            appendDocuments(context, sources, "同仁日報",
                    rerankDocuments(
                            dailyReportsSearchRequest.getQuery(),
                            hybridSearch(dailyReportsVectorStore, dailyReportsSearchRequest)));
        }
        if (githubQuestion) {
            appendDocuments(context, sources, "GitHub SDLC 事件",
                    search(githubEventsVectorStore, searchRequest));
        }
        return new ContextResult(context.toString(), List.copyOf(new LinkedHashSet<>(sources)));
    }

    /** 權威文件依角色過濾：員工看 PUBLIC 與 DEVELOPER；主管再加上 MANAGER。其他角色（含 ADMIN）一律查不到。 */
    static SearchRequest knowledgeDocsSearchRequest(SearchRequest base, String userRole) {
        List<String> accessibleRoles = switch (userRole == null ? "" : userRole.toUpperCase(Locale.ROOT)) {
            case "DEVELOPER" -> List.of("PUBLIC", "DEVELOPER");
            case "MANAGER" -> List.of("PUBLIC", "DEVELOPER", "MANAGER");
            default -> throw new IllegalArgumentException("Unsupported user role for knowledge document search");
        };
        FilterExpressionBuilder expressions = new FilterExpressionBuilder();
        FilterExpressionBuilder.Op accessFilter = expressions.eq("role_access", accessibleRoles.get(0));
        for (int index = 1; index < accessibleRoles.size(); index++) {
            accessFilter = expressions.or(accessFilter, expressions.eq("role_access", accessibleRoles.get(index)));
        }
        return SearchRequest.from(base).filterExpression(accessFilter.build()).build();
    }

    private List<Document> filterKnowledgeDocumentsByProject(String query, List<Document> documents) {
        if (documents == null || documents.isEmpty()) {
            return documents;
        }
        Matcher matcher = PROJECT_ID_PATTERN.matcher(query == null ? "" : query);
        LinkedHashSet<String> requestedProjectIds = new LinkedHashSet<>();
        while (matcher.find()) {
            requestedProjectIds.add(matcher.group().toUpperCase(Locale.ROOT));
        }
        if (requestedProjectIds.isEmpty()) {
            return documents;
        }
        return documents.stream()
                .filter(Objects::nonNull)
                .filter(document -> {
                    Map<String, Object> metadata = document.getMetadata();
                    Object projectValue = metadata.getOrDefault(
                            "project_id", metadata.getOrDefault("projectId", metadata.get("project")));
                    String project = projectValue == null ? "" : projectValue.toString().trim();
                    String text = document.getText() == null
                            ? "" : document.getText().toUpperCase(Locale.ROOT);
                    return requestedProjectIds.stream().anyMatch(projectId ->
                            projectId.equalsIgnoreCase(project) || text.contains(projectId));
                })
                .toList();
    }

    private boolean hybridEnabled;
    private int hybridPoolSize = 20;

    /** 混合檢索 (向量 + 關鍵字，審查待辦 13)：預設關閉，要用評測比較前後再決定是否開啟。 */
    @org.springframework.beans.factory.annotation.Value("${app.retrieval.hybrid.enabled:false}")
    public void setHybridEnabled(boolean hybridEnabled) {
        this.hybridEnabled = hybridEnabled;
    }

    /** 混合檢索時，向量檢索先取多少份當候選池 (之後再用 RRF 截回原本的份數)。 */
    @org.springframework.beans.factory.annotation.Value("${app.retrieval.hybrid.pool-size:20}")
    public void setHybridPoolSize(int hybridPoolSize) {
        this.hybridPoolSize = Math.max(1, hybridPoolSize);
    }

    /**
     * 開啟混合檢索時：先把候選池放大，再用 HybridRanker 合併向量與關鍵字排名，截回原本的 topK。
     * 相似度門檻為 0 的請求 (已用日期精確篩選) 不處理，維持原本「全部取回」的行為。
     * 權限過濾條件隨 SearchRequest 一起送出，這裡不會放寬。
     */
    private List<Document> hybridSearch(VectorStore store, SearchRequest request) {
        if (!hybridEnabled || request.getSimilarityThreshold() <= 0 || hybridPoolSize <= request.getTopK()) {
            return search(store, request);
        }
        SearchRequest widened = SearchRequest.from(request).topK(hybridPoolSize).build();
        List<Document> pool = search(store, widened);
        RequestMetrics.count("hybrid.fuse");
        return HybridRanker.fuse(request.getQuery(), pool, request.getTopK());
    }

    /** 向量檢索 (含把問題轉成向量的 Embedding 呼叫)；評測模式下記錄次數與耗時。 */
    private List<Document> search(VectorStore store, SearchRequest request) {
        RequestMetrics.count("vector.search");
        return RequestMetrics.time("retrieval", () -> store.similaritySearch(request));
    }

    /**
     * 重排序方式：llm (預設，多一次 Gemini 呼叫) 或 score (沿用向量相似度的順序，不呼叫 Gemini)。
     * 免費額度很緊 (每天 500 次、每分鐘 15 次)，score 可讓每題 RAG 少一次呼叫；是否值得要用評測腳本實測。
     */
    @org.springframework.beans.factory.annotation.Value("${app.rerank.mode:llm}")
    public void setRerankMode(String rerankMode) {
        this.rerankByScore = "score".equalsIgnoreCase(rerankMode == null ? "" : rerankMode.trim());
    }

    private List<Document> rerankDocuments(String userQuery, List<Document> candidates) {
        if (candidates == null) {
            return List.of();
        }
        List<Document> usableCandidates = candidates.stream()
                .filter(Objects::nonNull)
                .filter(document -> StringUtils.hasText(document.getText()))
                .toList();
        if (usableCandidates.size() <= 3) {
            return usableCandidates;
        }
        if (BroadCoverageRules.isBroadQuery(userQuery)) {
            // 「所有同仁」類問題需要很多份日報，全部保留，也不必花一次 Gemini 重排序
            return usableCandidates;
        }
        if (rerankByScore) {
            return usableCandidates.subList(0, 3);
        }

        StringBuilder candidateList = new StringBuilder();
        for (int index = 0; index < usableCandidates.size(); index++) {
            candidateList.append('[')
                    .append(index)
                    .append("]\n")
                    .append(usableCandidates.get(index).getText())
                    .append("\n\n");
        }

        RequestMetrics.count("gemini.rerank");
        String rerankResponse = RequestMetrics.time("rerank", () -> ModelText.join(rerankerChatClient.prompt()
                .system(PromptLibrary.load("rerank-system"))
                .user(PromptLibrary.load("rerank-user").formatted(userQuery, candidateList))
                .call()
                .chatResponse()));

        try {
            return parseRerankerResponse(rerankResponse, usableCandidates);
        } catch (IllegalStateException exception) {
            LOG.warn("Reranker returned an invalid response; using vector search order: {}",
                    exception.getMessage());
            return usableCandidates.subList(0, 3);
        }
    }

    static List<Document> parseRerankerResponse(String response, List<Document> candidates) {
        if (response == null || candidates == null || candidates.size() < 4) {
            throw new IllegalStateException("Reranker response or candidate list is invalid");
        }

        String[] indexTokens = response.trim().split(",", -1);
        if (indexTokens.length != 3) {
            throw new IllegalStateException("Reranker must return exactly three candidate indices");
        }

        LinkedHashSet<Integer> selectedIndices = new LinkedHashSet<>();
        for (String token : indexTokens) {
            String indexText = token.trim();
            if (!indexText.matches("\\d+")) {
                throw new IllegalStateException("Reranker returned a non-numeric candidate index");
            }

            int index;
            try {
                index = Integer.parseInt(indexText);
            } catch (NumberFormatException exception) {
                throw new IllegalStateException("Reranker returned an invalid candidate index", exception);
            }
            if (index >= candidates.size() || !selectedIndices.add(index)) {
                throw new IllegalStateException("Reranker returned an invalid or duplicate candidate index");
            }
        }

        List<Document> selectedDocuments = new ArrayList<>(3);
        selectedIndices.forEach(index -> selectedDocuments.add(candidates.get(index)));
        return List.copyOf(selectedDocuments);
    }

    private SearchRequest buildDailyReportsSearchRequest(String query, String userRole) {
        List<String> accessibleRoles = switch (userRole == null ? "" : userRole.toUpperCase()) {
            case "DEVELOPER" -> List.of("DEVELOPER", "PUBLIC");
            case "MANAGER" -> List.of("MANAGER", "DEVELOPER", "PUBLIC");
            default -> throw new IllegalArgumentException("Unsupported user role for daily report search");
        };

        FilterExpressionBuilder expressions = new FilterExpressionBuilder();
        FilterExpressionBuilder.Op accessFilter =
                expressions.eq("role_access", accessibleRoles.get(0));
        for (int index = 1; index < accessibleRoles.size(); index++) {
            accessFilter = expressions.or(accessFilter,
                    expressions.eq("role_access", accessibleRoles.get(index)));
        }
        if (authorResolver != null && "DEVELOPER".equalsIgnoreCase(userRole)) {
            // 員工只能檢索自己的日報；帳號沒有對應作者時，用一個不可能存在的值，確保查不到任何日報。
            String ownAuthor = authorResolver
                    .resolve(SecurityContextHolder.getContext().getAuthentication())
                    .orElse(NO_AUTHOR_MAPPING);
            accessFilter = expressions.and(accessFilter, expressions.eq("author", ownAuthor));
        }
        boolean broad = BroadCoverageRules.isBroadQuery(query);
        double threshold = 0.55;
        LocalDate today = LocalDate.now();
        Optional<LocalDate> day = broad ? QueryDates.singleDate(query, today) : Optional.empty();
        if (day.isEmpty() && QueryDates.dates(query, today).isEmpty()) {
            // 「昨天」「今天」「前天」：也直接用日期篩選。沒有那一天的日報就回「查無」，
            // 不能退回語意檢索，否則會拿別天的日報冒充「昨天」。
            day = QueryDates.relativeDay(query, today);
        }
        // 「所有同仁」類問題不能只留一位；其餘問題只在問句恰好指名一位同仁時才加作者條件
        String namedAuthor = broad ? null : singleNamedAuthor(query);
        if (day.isEmpty() && namedAuthor != null) {
            // 指名同仁 + 一個明確日期 (例如「林小華 12/04 的進度」)：同一人同一天最多兩份日報，
            // 用作者與日期精確篩選，不能靠語意相似度，否則同一人別天的日報會混進來
            day = QueryDates.singleDate(query, today);
        }
        if (day.isPresent()) {
            // 「某一天」：直接用日期篩選，不再靠語意相似度 (日報內容跟問句不像也要拿到)
            accessFilter = expressions.and(accessFilter,
                    expressions.eq("date", day.get().format(DateTimeFormatter.ISO_LOCAL_DATE)));
            if (namedAuthor != null && !"DEVELOPER".equalsIgnoreCase(userRole)) {
                // 員工的檢索已限定只能看自己的日報 (上面的 author 條件)，這裡只處理主管
                accessFilter = expressions.and(accessFilter, expressions.eq("author", namedAuthor));
            }
            threshold = 0.0;
        }
        return SearchRequest.builder()
                .query(query)
                .topK(broad ? BroadCoverageRules.BROAD_TOP_K : 8)
                .similarityThreshold(threshold)
                .filterExpression(accessFilter.build())
                .build();
    }

    /** 問句裡恰好出現一位已知同仁的名字時回傳那位；沒有、或同時指名多位 (或查不到作者清單) 回傳 null。 */
    private String singleNamedAuthor(String query) {
        if (dailyReportRepository == null || !StringUtils.hasText(query)) {
            return null;
        }
        List<String> mentioned = dailyReportRepository.findAuthors().stream()
                .filter(StringUtils::hasText)
                .filter(query::contains)
                .distinct()
                .toList();
        return mentioned.size() == 1 ? mentioned.get(0) : null;
    }

    private ChatResult summarizeLatestTeamProgress() {
        List<String> accessibleRoles = List.of("MANAGER", "DEVELOPER", "PUBLIC");
        List<DailyReportSqlRepository.TaskRow> latestRows =
                dailyReportRepository.findLatestTaskRows(accessibleRoles);
        Map<String, List<DailyReportSqlRepository.TaskRow>> byAuthor = new LinkedHashMap<>();
        for (DailyReportSqlRepository.TaskRow row : latestRows) {
            byAuthor.computeIfAbsent(row.author(), ignored -> new ArrayList<>()).add(row);
        }

        if (byAuthor.isEmpty()) {
            return new ChatResult(List.of(IntentCategory.DAILY_STATUS),
                    "目前沒有可檢視的最新團隊工作進度。", List.of(), ChatStatus.SUCCESS);
        }

        StringBuilder answer = new StringBuilder("各位同仁的最新工作進度：");
        List<ChatSource> sources = new ArrayList<>();
        byAuthor.forEach((author, tasks) -> {
            long completed = tasks.stream().filter(task -> task.progressPercent() >= 100).count();
            int totalProgress = tasks.stream().mapToInt(DailyReportSqlRepository.TaskRow::progressPercent).sum();
            double averageProgress = (double) totalProgress / tasks.size();
            String reportDate = tasks.get(0).reportDate().toString();
            answer.append("\n\n").append(author)
                    .append("（最新日報 ").append(reportDate).append("；完成 ")
                    .append(completed).append('/').append(tasks.size()).append(" 項，")
                    .append(String.format(Locale.ROOT, "%.1f", completed * 100.0 / tasks.size()))
                    .append("%；平均進度 ")
                    .append(String.format(Locale.ROOT, "%.1f", averageProgress)).append("%）");
            for (DailyReportSqlRepository.TaskRow task : tasks) {
                answer.append("\n- ").append(task.taskName()).append("：")
                        .append(task.progressPercent()).append('%');
                if (task.blocked()) {
                    answer.append("（卡關）");
                }
            }
            sources.add(new ChatSource("同仁最新日報", tasks.get(0).reportId(), null));
        });
        return new ChatResult(List.of(IntentCategory.DAILY_STATUS), answer.toString(), sources, ChatStatus.SUCCESS);
    }

    private static boolean isPrivilegedRole(String role) {
        return "MANAGER".equalsIgnoreCase(role);
    }

    /**
     * 這一句是不是屬於「分享操作紀錄」的流程：明確的分享／取消分享要求，或是對「待確認的分享卡片」的回覆。
     * 同一個對話同時有待確認的 IT 工單草稿時，單純的「取消」優先交給 IT 工單 (避免一句取消兩件事)。
     */
    private boolean isActionShareTurn(String conversationId, String userQuery) {
        if (ActionShareRules.isShareRequest(userQuery) || ActionShareRules.isRevokeRequest(userQuery)) {
            return true;
        }
        if (!actionShareHandler.hasPending(conversationId)) {
            return false;
        }
        if (ActionShareRules.isConfirmation(userQuery)) {
            return true;
        }
        boolean itDraftPending = itTicketHandler != null && itTicketHandler.hasPendingDraft(conversationId);
        return ActionShareRules.isCancelOfPending(userQuery) && !itDraftPending;
    }

    /**
     * 這一句是不是屬於「核准新人到職日」的流程：列出待核准、明確的核准／駁回，或是對待核准卡片的調整與取消。
     * 同一個對話同時有待確認的 IT 工單草稿或分享卡片時，單純的「取消」優先交給它們。
     */
    private boolean isStartDateTurn(String conversationId, String userQuery) {
        if (StartDateRules.isListRequest(userQuery) || StartDateRules.isConfirmation(userQuery)
                || StartDateRules.isRejection(userQuery)) {
            return true;
        }
        if (!startDateApprovalHandler.hasPending(conversationId)) {
            return false;
        }
        if (StartDateRules.isAdjustment(userQuery)) {
            return true;
        }
        boolean itDraftPending = itTicketHandler != null && itTicketHandler.hasPendingDraft(conversationId);
        boolean sharePending = actionShareHandler != null && actionShareHandler.hasPending(conversationId);
        return ItTicketRules.isCancellation(userQuery) && !itDraftPending && !sharePending;
    }

    /** 問題裡有指名一位「不是自己」的同仁 (只有在已注入作者對應與日報資料庫時才會判斷)。 */
    private boolean asksAboutAnotherColleague(String query) {
        if (authorResolver == null || dailyReportRepository == null) {
            return false;
        }
        String mentioned = AnalyticsChatHandler.detectAuthor(query, dailyReportRepository.findAuthors()).orElse(null);
        if (mentioned == null) {
            return false;
        }
        String own = authorResolver.resolve(SecurityContextHolder.getContext().getAuthentication()).orElse(null);
        return !mentioned.equals(own);
    }

    private String unknownQuotedAuthor(String query) {
        if (dailyReportRepository == null || !StringUtils.hasText(query)) {
            return null;
        }
        Matcher matcher = QUOTED_PERSON_PATTERN.matcher(query);
        if (!matcher.find()) {
            return null;
        }
        if (dailyReportRepository.findAuthors().stream().anyMatch(query::contains)) {
            return null;
        }
        return matcher.group(1);
    }

    private boolean hasManagerOnlyDailyReportMatch(String query) {
        FilterExpressionBuilder expressions = new FilterExpressionBuilder();
        SearchRequest managerOnlyRequest = SearchRequest.builder()
                .query(query)
                .topK(1)
                .similarityThreshold(0.55)
                .filterExpression(expressions.eq("role_access", "MANAGER").build())
                .build();
        List<Document> managerDocuments = search(dailyReportsVectorStore, managerOnlyRequest);
        return managerDocuments != null && managerDocuments.stream().anyMatch(Objects::nonNull);
    }

    private static boolean requestsManagerRestrictedReport(String query) {
        if (query == null) {
            return false;
        }
        String normalizedQuery = query.toLowerCase(Locale.ROOT);
        return List.of(
                        "主管專屬", "主管級", "主管專用", "薪資", "薪酬",
                        "考績", "績效決策", "績效分析", "salary", "payroll", "compensation")
                .stream()
                .anyMatch(normalizedQuery::contains);
    }

    private SearchRequest buildGitHubSearchRequest(String query, GitHubEventFilters filters) {
        SearchRequest.Builder builder = SearchRequest.builder()
                .query(query)
                .topK(3)
                .similarityThreshold(0.2);
        if (filters == null) {
            return builder.build();
        }

        FilterExpressionBuilder expressions = new FilterExpressionBuilder();
        List<FilterExpressionBuilder.Op> conditions = new ArrayList<>();
        addTextCondition(conditions, expressions, "event_type", filters.eventType());
        addTextCondition(conditions, expressions, "repository", filters.repository());
        addTextCondition(conditions, expressions, "author", filters.author());
        addTextCondition(conditions, expressions, "state", filters.state());
        addTextCondition(conditions, expressions, "labels", filters.label());
        addTextCondition(conditions, expressions, "reference_types", filters.referenceType());
        addTextCondition(conditions, expressions, "reference_ids", filters.referenceId());
        if (filters.number() != null) {
            conditions.add(expressions.eq("number", filters.number()));
        }
        if (!conditions.isEmpty()) {
            FilterExpressionBuilder.Op combined = conditions.get(0);
            for (int index = 1; index < conditions.size(); index++) {
                combined = expressions.and(combined, conditions.get(index));
            }
            builder.filterExpression(combined.build());
        }
        return builder.build();
    }

    private void addTextCondition(
            List<FilterExpressionBuilder.Op> conditions,
            FilterExpressionBuilder expressions,
            String field,
            String value) {
        if (StringUtils.hasText(value)) {
            conditions.add(expressions.eq(field, value.trim()));
        }
    }

    private void appendDocuments(
            StringBuilder context,
            List<ChatSource> sources,
            String sourceLabel,
            List<Document> documents) {
        if (documents == null || documents.isEmpty()) {
            return;
        }

        List<Document> usableDocuments = documents.stream()
                .filter(Objects::nonNull)
                .filter(document -> StringUtils.hasText(document.getText()))
                .toList();
        String sourceContext = usableDocuments.stream()
                .map(document -> formatSourceContext(sourceLabel, document))
                .collect(Collectors.joining("\n---\n"));
        if (!sourceContext.isBlank()) {
            if (!context.isEmpty()) {
                context.append("\n---\n");
            }
            context.append("【").append(sourceLabel).append("】\n").append(sourceContext);
            usableDocuments.stream()
                    .map(document -> toChatSource(sourceLabel, document.getMetadata()))
                    .forEach(sources::add);
        }
    }

    private String formatSourceContext(String sourceLabel, Document document) {
        ChatSource source = toChatSource(sourceLabel, document.getMetadata());
        String citation = StringUtils.hasText(source.url())
                ? source.reference() + " | " + source.url()
                : source.reference();
        return "【來源：" + citation + "】\n" + document.getText();
    }

    private ChatSource toChatSource(String label, Map<String, Object> metadata) {
        String reference = switch (label) {
            case "權威知識庫文件" -> {
                String title = firstMetadataValue(metadata, "title");
                String documentId = firstMetadataValue(metadata, "document_id");
                yield StringUtils.hasText(title) && StringUtils.hasText(documentId)
                        ? title + " (" + documentId + ")"
                        : StringUtils.hasText(title) ? title : documentId;
            }
            case "同仁日報" -> firstMetadataValue(metadata, "report_id", "date");
            default -> {
                String eventType = firstMetadataValue(metadata, "event_type");
                String eventId = firstMetadataValue(metadata, "number", "external_id");
                yield StringUtils.hasText(eventType) && StringUtils.hasText(eventId)
                        ? eventType + " #" + eventId
                        : firstMetadataValue(metadata, "external_id");
            }
        };
        String url = firstMetadataUrl(metadata, "reference_urls", "source_url");
        return new ChatSource(label, StringUtils.hasText(reference) ? reference : "檢索文件", url);
    }

    private String firstMetadataValue(Map<String, Object> metadata, String... keys) {
        for (String key : keys) {
            Object value = metadata.get(key);
            if (value != null && StringUtils.hasText(value.toString())) {
                return value.toString();
            }
        }
        return "";
    }

    private String firstMetadataUrl(Map<String, Object> metadata, String... keys) {
        for (String key : keys) {
            Object value = metadata.get(key);
            if (value instanceof Collection<?> values) {
                for (Object candidate : values) {
                    if (candidate != null && isHttpUrl(candidate.toString())) {
                        return candidate.toString();
                    }
                }
            } else if (value != null && isHttpUrl(value.toString())) {
                return value.toString();
            }
        }
        return null;
    }

    private boolean isHttpUrl(String value) {
        return value.startsWith("https://") || value.startsWith("http://");
    }

    private String generateAnswer(
            String conversationId, String userQuery, String userRole, String instructions, String context) {
        String systemPrompt = PromptLibrary.load("answer-system").formatted(userRole != null ? userRole : "一般員工",
                instructions, HANDOVER_TOOL_GUIDANCE);

        RequestMetrics.count("gemini.answer");
        return ModelText.join(RequestMetrics.time("llm_answer", () -> chatClient.prompt()
                .system(systemPrompt)
                .user(PromptLibrary.load("answer-user").formatted(userQuery, context))
                .advisors(advisorSpec -> advisorSpec.param(ChatMemory.CONVERSATION_ID, conversationId))
                .tools(sdLcActionTools)
                .call()
                .chatResponse()));
    }

    /**
     * 回答有引用資料且提到請假時，由伺服器補上「是否建立交接 Issue」的詢問 (Step 5g)，
     * 不再依賴 Gemini 是否記得多問一句；詢問只是文字，真正建立仍要使用者在確認卡片按確認。
     */
    private String offerHandoverIssue(String conversationId, String answer, boolean hasSources) {
        if (handoverIssueHandler == null || !hasSources || answer == null
                || !answer.contains("請假") || answer.contains(HANDOVER_OFFER)) {
            return answer;
        }
        handoverOffered.add(conversationId);
        return answer + "\n\n" + HANDOVER_OFFER + "若需要，請確認並提供接手人的 GitHub 使用者名稱。";
    }

    private boolean isAwaitingHandoverConfirmation(String conversationId) {
        if (handoverOffered.remove(conversationId)) {
            return true;
        }
        List<Message> messages = chatMemory.get(conversationId);
        for (int index = messages.size() - 1; index >= 0; index--) {
            if (messages.get(index) instanceof AssistantMessage assistantMessage) {
                        String lastAnswer = assistantMessage.getText();
                        return lastAnswer != null
                                && lastAnswer.contains("是否需要為您自動建立一張 GitHub 交接 Issue？");
            }
        }
        return false;
    }

    private void rememberTurn(String conversationId, String userQuery, String answer) {
        chatMemory.add(conversationId, List.of(
                new UserMessage(userQuery),
                new AssistantMessage(answer)));
    }

    private String scopedConversationId(String userId, String conversationId) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(conversationId)) {
            throw new IllegalArgumentException("User ID and conversation ID are required for chat memory.");
        }
        return userId + ":" + conversationId;
    }

    private record ContextResult(String text, List<ChatSource> sources) {}

    public record ChatSource(String label, String reference, String url) {}

    public record ChatResult(
            List<IntentCategory> intents,
            String answer,
            List<ChatSource> references,
            ChatStatus status,
            ActionCard action,
            List<DelegatedHandoverSummary.ProgressPoint> progressTrend) {
        public ChatResult {
            intents = List.copyOf(intents);
            references = references == null ? List.of() : List.copyOf(references);
            progressTrend = progressTrend == null ? List.of() : List.copyOf(progressTrend);
            Objects.requireNonNull(status, "status must not be null");
        }

        public ChatResult(
                List<IntentCategory> intents, String answer, List<ChatSource> references,
                ChatStatus status, ActionCard action) {
            this(intents, answer, references, status, action, List.of());
        }

        public ChatResult(
                List<IntentCategory> intents, String answer, List<ChatSource> references, ChatStatus status) {
            this(intents, answer, references, status, null, List.of());
        }

        public ChatResult(List<IntentCategory> intents, String answer, List<ChatSource> references) {
            this(intents, answer, references, ChatStatus.SUCCESS, null, List.of());
        }

        public ChatResult(List<IntentCategory> intents, String answer) {
            this(intents, answer, List.of(), ChatStatus.SUCCESS, null, List.of());
        }

        public ChatResult(
                List<IntentCategory> intents, String answer, ChatStatus status) {
            this(intents, answer, List.of(), status, null, List.of());
        }

        public ChatResult(IntentCategory intent, String answer) {
            this(List.of(intent), answer, List.of(), ChatStatus.SUCCESS, null, List.of());
        }

        public ChatResult(IntentCategory intent, String answer, ChatStatus status) {
            this(List.of(intent), answer, List.of(), status, null, List.of());
        }

        public IntentCategory intent() {
            return intents.get(0);
        }
    }
}