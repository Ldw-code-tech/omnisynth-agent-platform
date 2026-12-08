package com.omnisynth.search;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.BizException;
import com.omnisynth.knowledge.KnowledgeBaseEntity;
import com.omnisynth.knowledge.KnowledgeBaseRepository;
import com.omnisynth.mcp.McpServiceEntity;
import com.omnisynth.mcp.McpServiceRepository;
import com.omnisynth.operate.AnnouncementEntity;
import com.omnisynth.operate.AnnouncementRepository;
import com.omnisynth.workflow.WorkflowEntity;
import com.omnisynth.workflow.WorkflowRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 全局搜索服务。
 *
 * <p>跨智能体、工作流、知识库、MCP 服务、用户与公告统一检索，各类资产
 * 返回统一的标题、副标题、状态与更新时间，便于前端聚合展示。</p>
 */
@Service
public class SearchService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final AgentRepository agentRepository;
    private final WorkflowRepository workflowRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final McpServiceRepository mcpServiceRepository;
    private final UserRepository userRepository;
    private final AnnouncementRepository announcementRepository;
    private final com.omnisynth.knowledge.KnowledgeChunkRepository chunkRepository;

    public SearchService(AgentRepository agentRepository, WorkflowRepository workflowRepository,
                         KnowledgeBaseRepository knowledgeBaseRepository,
                         McpServiceRepository mcpServiceRepository,
                         UserRepository userRepository,
                         AnnouncementRepository announcementRepository,
                         com.omnisynth.knowledge.KnowledgeChunkRepository chunkRepository) {
        this.agentRepository = agentRepository;
        this.workflowRepository = workflowRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.mcpServiceRepository = mcpServiceRepository;
        this.userRepository = userRepository;
        this.announcementRepository = announcementRepository;
        this.chunkRepository = chunkRepository;
    }

    @Transactional(readOnly = true)
    public SearchDtos.SearchResult search(String keyword, int limit) {
        if (keyword == null || keyword.isBlank()) {
            throw BizException.badRequest("搜索关键词不能为空");
        }
        String kw = keyword.trim().toLowerCase(Locale.ROOT);
        int perType = Math.max(1, Math.min(limit <= 0 ? 5 : limit, 20));
        List<SearchDtos.SearchHit> hits = new ArrayList<>();

        agentRepository.findAllByOrderByUpdatedAtDesc().stream()
                .filter(a -> matches(kw, a.getName(), a.getDomain(), a.getDescription()))
                .limit(perType)
                .forEach(a -> hits.add(new SearchDtos.SearchHit("智能体", a.getId(), a.getName(),
                        join(a.getDomain(), a.getForm()), a.getStatus(), time(a.getUpdatedAt()))));

        workflowRepository.findAll().stream()
                .filter(w -> matches(kw, w.getName(), w.getDomain(), w.getDescription(), w.getOwner()))
                .limit(perType)
                .forEach(w -> hits.add(new SearchDtos.SearchHit("工作流", w.getId(), w.getName(),
                        join(w.getDomain(), w.getOwner()), w.getStatus(), time(w.getUpdatedAt()))));

        knowledgeBaseRepository.findAllByOrderByUpdatedAtDesc().stream()
                .filter(k -> matches(kw, k.getName(), k.getDescription(), k.getOwner()))
                .limit(perType)
                .forEach(k -> hits.add(new SearchDtos.SearchHit("知识库", k.getId(), k.getName(),
                        join(k.getDepartment(), k.getVisibility()), k.getStatus(), time(k.getUpdatedAt()))));

        mcpServiceRepository.findAllByOrderByUpdatedAtDesc().stream()
                .filter(s -> matches(kw, s.getName(), s.getSystem(), s.getDescription()))
                .limit(perType)
                .forEach(s -> hits.add(new SearchDtos.SearchHit("MCP 服务", s.getId(), s.getName(),
                        join(s.getSystem(), s.getTransport()), s.getStatus(), time(s.getUpdatedAt()))));

        userRepository.findAll().stream()
                .filter(u -> matches(kw, u.getName(), u.getAccount(), u.getDepartment()))
                .limit(perType)
                .forEach(u -> hits.add(new SearchDtos.SearchHit("用户", u.getId(), u.getName(),
                        join(u.getAccount(), u.getDepartment()), u.getStatus(), time(u.getLastLogin()))));

        announcementRepository.findAllByOrderByPublishedAtDesc().stream()
                .filter(n -> matches(kw, n.getTitle(), n.getContent(), n.getType()))
                .limit(perType)
                .forEach(n -> hits.add(new SearchDtos.SearchHit("公告", n.getId(), n.getTitle(),
                        n.getType(), "", time(n.getPublishedAt()))));

        // 知识片段全文检索：直接匹配切片正文，支持定位到具体文档与段落
        chunkRepository.findAll().stream()
                .filter(chunk -> matches(kw, chunk.getContent(), chunk.getDocName(), chunk.getKeywords()))
                .limit(perType)
                .forEach(chunk -> {
                    String kbName = knowledgeBaseRepository.findById(chunk.getKbId())
                            .map(KnowledgeBaseEntity::getName).orElse("知识库");
                    hits.add(new SearchDtos.SearchHit("知识片段", chunk.getDocId(),
                            chunk.getDocName() + " · 第" + chunk.getSeq() + "段",
                            kbName, "", ""));
                });

        return new SearchDtos.SearchResult(keyword.trim(), hits.size(), hits);
    }

    private boolean matches(String keyword, String... fields) {
        for (String field : fields) {
            if (field != null && field.toLowerCase(Locale.ROOT).contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private String join(String left, String right) {
        String a = left == null ? "" : left;
        String b = right == null ? "" : right;
        if (a.isEmpty()) {
            return b;
        }
        return b.isEmpty() ? a : a + " · " + b;
    }

    private String time(LocalDateTime value) {
        return value == null ? "" : value.format(TIME_FMT);
    }
}
