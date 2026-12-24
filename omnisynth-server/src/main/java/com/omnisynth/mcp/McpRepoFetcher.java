package com.omnisynth.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 第三方仓库抓取器（工具导入功能）。
 *
 * <p>支持 GitHub / Gitee / GitLab 托管仓库与其余开放 HTTP 地址：</p>
 * <ul>
 *   <li>GitHub：api.github.com 元信息 + raw.githubusercontent.com 原始文件；</li>
 *   <li>Gitee：gitee.com/api/v5 元信息 + /raw/ 原始文件；</li>
 *   <li>GitLab：gitlab.com/api/v4 元信息 + /-/raw/ 原始文件；</li>
 *   <li>其他：按常见 raw 路径规则与页面内容做尽力抓取。</li>
 * </ul>
 *
 * <p>抓取范围刻意收敛：只取 README、构建清单（package.json / pyproject.toml）、
 * MCP 配置与工具相关源码，单文件截断 8KB、总量 60KB，
 * 既满足大模型分析需要，也避免超大仓库拖垮调用。</p>
 */
@Component
public class McpRepoFetcher {

    private static final Logger log = LoggerFactory.getLogger(McpRepoFetcher.class);

    /** 最多抓取的文件数 */
    private static final int MAX_FILES = 12;
    /** 单文件最大字符数 */
    private static final int MAX_FILE_CHARS = 8000;
    /** 抓取总字符预算 */
    private static final int MAX_TOTAL_CHARS = 60000;

    /** 工具相关文件的路径关键词 */
    private static final List<String> TOOL_HINTS = List.of(
            "tool", "tools", "capability", "function", "server", "handler", "action");

    /** 直接纳入的关键文件名 */
    private static final List<String> KEY_FILES = List.of(
            "readme.md", "readme.en.md", "readme.rst", "readme.txt", "readme",
            "package.json", "pyproject.toml", "setup.py", "requirements.txt",
            "mcp.json", ".mcp.json", "mcp_config.json", "manifest.yml");

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    /** 可选 GitHub Token：把匿名 API 配额从 60 次/小时提升到 5000 次/小时 */
    private final String githubToken;

    public McpRepoFetcher(ObjectMapper objectMapper,
                          @Value("${omnisynth.mcp.github-token:}") String githubToken) {
        this.objectMapper = objectMapper;
        this.githubToken = githubToken == null ? "" : githubToken.trim();
        // 强制 HTTP/1.1：raw.githubusercontent.com 在 HTTP/2 下对连续请求易返回 RST_STREAM，
        // 表现为 "Stream cancelled"，HTTP/1.1 更稳定
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * 构造 API 请求：配置了 Token 时自动附加鉴权头。
     *
     * <p>GitHub 匿名配额仅 60 次/小时，技能扫描需按目录下探，大仓库极易耗尽后返回 403；
     * 配置 Token 后提升到 5000 次/小时。</p>
     */
    private HttpRequest.Builder apiRequest(String url) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("Accept", "application/json")
                .header("User-Agent", "OmniSynth-Platform/1.0 (MCP tool import)")
                .GET();
        if (!githubToken.isEmpty()) {
            builder.header("Authorization", "Bearer " + githubToken);
        }
        return builder;
    }

    /**
     * 抓取仓库上下文。
     *
     * @param repoUrl 仓库链接（http/https，公网）
     * @return 仓库元信息与关键文件内容
     */
    public McpImportDtos.RepoContext fetch(String repoUrl) {
        McpImportParser.validateRepoUrl(repoUrl);
        String url = repoUrl.trim();
        URI uri = URI.create(url);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        String path = uri.getPath() == null ? "" : uri.getPath();
        // 去掉 .git 后缀与首尾斜杠
        path = path.replaceAll("\\.git$", "").replaceAll("^/+|/+$", "");
        String[] segments = path.isEmpty() ? new String[0] : path.split("/");

        String repoType;
        String owner;
        String repo;
        String branch = null;
        if (host.contains("github.com")) {
            repoType = "github";
            if (segments.length < 2) {
                throw BizException.badRequest("GitHub 链接需形如 https://github.com/{owner}/{repo}");
            }
            owner = segments[0];
            repo = segments[1];
            branch = segments.length >= 4 && "tree".equals(segments[2]) ? segments[3] : null;
        } else if (host.contains("gitee.com")) {
            repoType = "gitee";
            if (segments.length < 2) {
                throw BizException.badRequest("Gitee 链接需形如 https://gitee.com/{owner}/{repo}");
            }
            owner = segments[0];
            repo = segments[1];
            branch = segments.length >= 4
                    && ("tree".equals(segments[2]) || "blob".equals(segments[2])) ? segments[3] : null;
        } else if (host.contains("gitlab.com")) {
            repoType = "gitlab";
            if (segments.length < 2) {
                throw BizException.badRequest("GitLab 链接需形如 https://gitlab.com/{owner}/{repo}");
            }
            owner = segments[0];
            repo = segments[1];
            branch = segments.length >= 4
                    && ("tree".equals(segments[2]) || "blob".equals(segments[2])) ? segments[3] : null;
        } else {
            repoType = "other";
            if (segments.length < 1) {
                throw BizException.badRequest("无法从链接解析仓库名称：" + url);
            }
            owner = segments.length >= 2 ? segments[0] : "";
            repo = segments[segments.length - 1];
        }

        McpImportDtos.RepoContext context;
        try {
            context = switch (repoType) {
                case "github" -> fetchGithub(owner, repo, branch);
                case "gitee" -> fetchGitee(owner, repo, branch);
                case "gitlab" -> fetchGitlab(owner, repo, branch);
                default -> fetchOther(url, owner, repo);
            };
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("抓取仓库失败：{} {}", url, e.getMessage());
            throw new BizException(502, "仓库抓取失败：" + e.getMessage()
                    + "。请确认链接可公开访问（私有仓库需平台配置只读令牌后再支持）");
        }
        if (context.files().isEmpty()) {
            throw new BizException(502, "未抓取到任何仓库文件，请确认仓库可公开访问且包含 README 或工具源码");
        }
        return context;
    }

    /* ============================================================
     * SKILL.md 抓取（技能导入）
     * ============================================================ */

    /** 单个 SKILL.md 最大字符数：技能文档通常 5~20KB，给足余量但不无限膨胀 */
    private static final int MAX_SKILL_CHARS = 60000;
    /** 一次最多返回的 SKILL.md 数量 */
    private static final int MAX_SKILL_FILES = 50;

    /**
     * 抓取仓库中所有 SKILL.md 原文。
     *
     * <p>与 {@link #fetch} 的区别：不做文件筛选、不调大模型，直接把仓库里的
     * SKILL.md 原样返回，由调用方交给技能解析器逐个入库。
     * 适配 Claude Skills / Agent Skills 等以 SKILL.md 描述能力的仓库布局。</p>
     *
     * @param repoUrl 仓库链接（http/https，公网）
     * @return 仓库元信息与全部 SKILL.md 原文
     */
    public McpImportDtos.RepoContext fetchSkillFiles(String repoUrl) {
        McpImportParser.validateRepoUrl(repoUrl);
        String url = repoUrl.trim();
        URI uri = URI.create(url);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        String path = uri.getPath() == null ? "" : uri.getPath();
        path = path.replaceAll("\\.git$", "").replaceAll("^/+|/+$", "");
        String[] segments = path.isEmpty() ? new String[0] : path.split("/");

        String repoType;
        String owner;
        String repo;
        String branch = null;
        if (host.contains("github.com")) {
            repoType = "github";
            if (segments.length < 2) {
                throw BizException.badRequest("GitHub 链接需形如 https://github.com/{owner}/{repo}");
            }
            owner = segments[0];
            repo = segments[1];
            branch = segments.length >= 4 && "tree".equals(segments[2]) ? segments[3] : null;
        } else if (host.contains("gitee.com")) {
            repoType = "gitee";
            if (segments.length < 2) {
                throw BizException.badRequest("Gitee 链接需形如 https://gitee.com/{owner}/{repo}");
            }
            owner = segments[0];
            repo = segments[1];
            branch = segments.length >= 4
                    && ("tree".equals(segments[2]) || "blob".equals(segments[2])) ? segments[3] : null;
        } else if (host.contains("gitlab.com")) {
            repoType = "gitlab";
            if (segments.length < 2) {
                throw BizException.badRequest("GitLab 链接需形如 https://gitlab.com/{owner}/{repo}");
            }
            owner = segments[0];
            repo = segments[1];
            branch = segments.length >= 4
                    && ("tree".equals(segments[2]) || "blob".equals(segments[2])) ? segments[3] : null;
        } else {
            throw BizException.badRequest("技能导入目前支持 GitHub / Gitee / GitLab 公开仓库：" + url);
        }

        try {
            String effectiveBranch = branch == null
                    ? defaultBranchOf(repoType, owner, repo) : branch;
            List<String> allPaths = listRepoPaths(repoType, owner, repo, effectiveBranch);
            List<String> skillPaths = allPaths.stream()
                    .filter(p -> p.toLowerCase(Locale.ROOT).endsWith("skill.md"))
                    .limit(MAX_SKILL_FILES)
                    .toList();
            List<McpImportDtos.RepoFile> files = new ArrayList<>();
            List<String> failed = new ArrayList<>();
            // 并行抓取：技能文件之间互不依赖，串行请求会让大仓库的扫描拖到两分钟以上
            String finalBranch = effectiveBranch;
            java.util.concurrent.ExecutorService executor =
                    java.util.concurrent.Executors.newFixedThreadPool(
                            Math.min(6, Math.max(1, skillPaths.size())));
            try {
                List<java.util.concurrent.Future<String[]>> futures = new ArrayList<>();
                for (String p : skillPaths) {
                    futures.add(executor.submit(() -> new String[]{
                            p, readRawFileWithRetry(repoType, owner, repo, finalBranch, p)}));
                }
                for (var future : futures) {
                    String[] pair = future.get();
                    String raw = pair[1];
                    if (raw != null && !raw.isBlank()) {
                        String content = raw.length() > MAX_SKILL_CHARS
                                ? raw.substring(0, MAX_SKILL_CHARS) : raw;
                        files.add(new McpImportDtos.RepoFile(pair[0], content));
                    } else {
                        failed.add(pair[0]);
                    }
                }
            } finally {
                executor.shutdownNow();
            }
            if (!failed.isEmpty()) {
                log.warn("以下 SKILL.md 抓取失败：{}", failed);
            }
            return new McpImportDtos.RepoContext(
                    repositoryUrl(repoType, owner, repo), repoType, owner, repo,
                    effectiveBranch, "", files);
        } catch (BizException e) {
            throw e;
        } catch (java.net.http.HttpTimeoutException e) {
            // 超时多半是访问 GitHub 受限或配额耗尽，给出可操作的提示而非原始异常名
            log.warn("抓取仓库技能超时：{} {}", url, e.getMessage());
            throw new BizException(504, "访问代码仓库超时。可能原因：网络到 GitHub 不稳定，"
                    + "或 GitHub 匿名接口配额（60 次/小时）已用尽。请稍后重试；"
                    + "频繁使用时建议由管理员配置 GitHub 访问令牌");
        } catch (Exception e) {
            log.warn("抓取仓库技能失败：{} {}", url, e.getMessage());
            throw new BizException(502, "仓库抓取失败：" + e.getMessage()
                    + "。请确认链接可公开访问");
        }
    }

    /**
     * 读取单个 SKILL.md，失败重试一次。
     *
     * <p>GitHub raw 在大仓库上偶发 HTTP/2 RST_STREAM（连接被对端重置），
     * 单次失败不代表文件不存在，因此重试一次再判定失败。</p>
     */
    private String readRawFileWithRetry(String repoType, String owner, String repo,
                                        String branch, String path)
            throws IOException, InterruptedException {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                String raw = readRawFile(repoType, owner, repo, branch, path);
                if (raw != null) {
                    return raw;
                }
            } catch (IOException e) {
                if (attempt == 1) {
                    log.warn("SKILL.md 抓取失败（已重试）：{} {}", path, e.getMessage());
                    return null;
                }
                Thread.sleep(300);
            }
        }
        return null;
    }

    /** 目录下探深度上限：SKILL.md 通常位于 1~4 层，再深多数是源码目录 */
    private static final int MAX_DIR_DEPTH = 4;

    /**
     * 查找仓库中的 SKILL.md 路径。
     *
     * <p><b>为什么不用递归树接口</b>：实测该接口在本机房网络下拉 2500+ 文件的仓库
     * 需 180 秒以上仍不返回（响应 2.6MB），完全不可用。</p>
     *
     * <p><b>为什么不用深度遍历</b>：GitHub 匿名 API 配额仅 60 次/小时，
     * 逐层下探目录很容易把配额打满后返回 403。</p>
     *
     * <p>因此采用三层策略：先并发探测常见技能目录（请求数固定且很少），
     * 命中即返回；都没命中时再用代码搜索兜底；两者皆空才回退到逐层遍历。</p>
     */
    private List<String> listGithubPathsByContents(String owner, String repo, String branch)
            throws IOException, InterruptedException {
        // 第一层：并发探测常见技能目录，命中即止
        List<String> common = probeCommonSkillDirs(owner, repo, branch);
        if (!common.isEmpty()) {
            log.info("技能目录探测命中 {} 个 SKILL.md（{}）", common.size(), owner + "/" + repo);
            return common;
        }
        // 第二层：代码搜索兜底，单次请求拿全仓结果
        List<String> searched = searchSkillFiles(owner, repo);
        if (!searched.isEmpty()) {
            log.info("代码搜索命中 {} 个 SKILL.md（{}）", searched.size(), owner + "/" + repo);
            return searched;
        }
        // 第三层：逐层遍历（请求数最多，仅在前两层都失败时使用）
        log.info("常见目录与搜索均未命中，回退逐层遍历：{}/{}", owner, repo);
        return walkGithubDirs(owner, repo, branch);
    }
    /** 常见的技能目录候选：覆盖 Claude / Agent Skills / Cursor 等主流布局 */
    private static final List<String> COMMON_SKILL_DIRS = List.of(
            ".agents/skills", "skills", ".claude/skills", ".cursor/skills",
            ".cursor-plugin/skills", "agent-skills", "capabilities", "tools");

    /**
     * 并发探测常见技能目录。
     *
     * <p>每个候选目录各发一次请求，全部并发；请求数上限为候选目录数（8 次），
     * 远低于匿名配额，且任一目录 404 只表示不存在，不影响其余。</p>
     */
    private List<String> probeCommonSkillDirs(String owner, String repo, String branch)
            throws InterruptedException {
        List<String> found = java.util.Collections.synchronizedList(new ArrayList<>());
        // 记录是否命中限流：限流时不能把「读不到目录」当成「仓库没有技能」，
        // 否则用户会看到误导性的「未找到 SKILL.md」
        java.util.concurrent.atomic.AtomicReference<BizException> rateLimited =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(COMMON_SKILL_DIRS.size());
        try {
            List<java.util.concurrent.Future<?>> tasks = new ArrayList<>();
            for (String dir : COMMON_SKILL_DIRS) {
                tasks.add(pool.submit(() -> {
                    try {
                        collectSkillMdUnder(owner, repo, branch, dir, 1, found);
                    } catch (BizException e) {
                        if (e.getMessage() != null && e.getMessage().contains("限流")) {
                            rateLimited.compareAndSet(null, e);
                        }
                        log.debug("探测目录失败：{} {}", dir, e.getMessage());
                    } catch (Exception e) {
                        log.debug("探测目录异常：{} {}", dir, e.getMessage());
                    }
                }));
            }
            for (var task : tasks) {
                try {
                    task.get();
                } catch (java.util.concurrent.ExecutionException e) {
                    log.debug("目录探测任务异常：{}", e.getMessage());
                }
            }
        } finally {
            pool.shutdownNow();
        }
        // 一个技能都没找到又撞上限流时，直接把限流原因抛给用户
        if (found.isEmpty() && rateLimited.get() != null) {
            throw rateLimited.get();
        }
        return new ArrayList<>(found);
    }

    /** 读取某目录，收集其中的 SKILL.md；depth 允许再下探一层子目录 */
    private void collectSkillMdUnder(String owner, String repo, String branch,
                                     String dir, int depth, List<String> out) {
        try {
            String api = "https://api.github.com/repos/" + owner + "/" + repo
                    + "/contents/" + dir + "?ref=" + branch;
            JsonNode items = getJson(api);
            if (!items.isArray()) {
                return;
            }
            List<String> subDirs = new ArrayList<>();
            for (JsonNode item : items) {
                String type = item.path("type").asText();
                String path = item.path("path").asText();
                if ("file".equals(type) && path.toLowerCase(Locale.ROOT).endsWith("skill.md")) {
                    out.add(path);
                } else if ("dir".equals(type) && depth > 0) {
                    subDirs.add(path);
                }
            }
            // 常见布局是 <dir>/<skill-name>/SKILL.md，需要再进一层
            for (String sub : subDirs) {
                collectSkillMdUnder(owner, repo, branch, sub, depth - 1, out);
            }
        } catch (BizException | IOException e) {
            log.debug("目录不存在或不可读：{} {}", dir, e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 代码搜索兜底：一次请求取回仓库内全部 SKILL.md 路径 */
    private List<String> searchSkillFiles(String owner, String repo) {
        try {
            String api = "https://api.github.com/search/code?q=filename:SKILL.md+repo:"
                    + owner + "/" + repo + "&per_page=100";
            JsonNode result = getJson(api);
            List<String> paths = new ArrayList<>();
            for (JsonNode item : result.path("items")) {
                String path = item.path("path").asText("");
                if (!path.isBlank()) {
                    paths.add(path);
                }
            }
            return paths;
        } catch (Exception e) {
            log.debug("代码搜索失败：{}", e.getMessage());
            return List.of();
        }
    }

    /** 逐层遍历目录（请求数最多，作为最后兜底） */
    private List<String> walkGithubDirs(String owner, String repo, String branch)
            throws IOException, InterruptedException {
        List<String> found = new ArrayList<>();
        java.util.Deque<String[]> queue = new java.util.ArrayDeque<>();
        queue.add(new String[]{"", "0"});
        int requests = 0;
        while (!queue.isEmpty() && requests < 40 && found.size() < MAX_SKILL_FILES) {
            String[] head = queue.poll();
            String dir = head[0];
            int depth = Integer.parseInt(head[1]);
            String api = dir.isEmpty()
                    ? "https://api.github.com/repos/" + owner + "/" + repo + "/contents/"
                    : "https://api.github.com/repos/" + owner + "/" + repo + "/contents/"
                            + dir + "?ref=" + branch;
            requests++;
            JsonNode items;
            try {
                items = getJson(api);
            } catch (IOException e) {
                log.debug("目录读取失败，跳过：{} {}", dir, e.getMessage());
                continue;
            }
            if (!items.isArray()) {
                continue;
            }
            for (JsonNode item : items) {
                String type = item.path("type").asText();
                String path = item.path("path").asText();
                if ("file".equals(type) && path.toLowerCase(Locale.ROOT).endsWith("skill.md")) {
                    found.add(path);
                } else if ("dir".equals(type) && depth < MAX_DIR_DEPTH) {
                    queue.add(new String[]{path, String.valueOf(depth + 1)});
                }
            }
        }
        return found;
    }

    /** 列仓库全部文件路径（不含目录） */
    private List<String> listRepoPaths(String repoType, String owner, String repo, String effectiveBranch)
            throws IOException, InterruptedException {
        // GitHub 的递归树接口在数千文件的仓库上实测需 120 秒（响应 2.6MB），
        // 而 Contents API 单层只需约 1 秒。技能只分布在少数目录，
        // 因此按目录逐层下探、命中深度上限即停，避免拉整棵树。
        if ("github".equals(repoType)) {
            return listGithubPathsByContents(owner, repo, effectiveBranch);
        }
        List<String> paths = new ArrayList<>();
        switch (repoType) {
            case "github" -> {
                JsonNode tree = getJson("https://api.github.com/repos/" + owner + "/" + repo
                        + "/git/trees/" + effectiveBranch + "?recursive=1");
                for (JsonNode item : tree.path("tree")) {
                    if ("blob".equals(item.path("type").asText())) {
                        paths.add(item.path("path").asText());
                    }
                }
            }
            case "gitee" -> {
                JsonNode tree = getJson("https://gitee.com/api/v5/repos/" + owner + "/" + repo
                        + "/git/trees/" + effectiveBranch + "?recursive=1");
                for (JsonNode item : tree.path("tree")) {
                    if ("blob".equals(item.path("type").asText())) {
                        paths.add(item.path("path").asText());
                    }
                }
            }
            default -> {
                String projectPath = java.net.URLEncoder.encode(owner + "/" + repo,
                        StandardCharsets.UTF_8).replace("+", "%20");
                JsonNode tree = getJson("https://gitlab.com/api/v4/projects/" + projectPath
                        + "/repository/tree?ref="
                        + java.net.URLEncoder.encode(effectiveBranch, StandardCharsets.UTF_8)
                        + "&recursive=true&per_page=100");
                for (JsonNode item : tree) {
                    if ("blob".equals(item.path("type").asText())) {
                        paths.add(item.path("path").asText());
                    }
                }
            }
        }
        return paths;
    }

    /** 仓库默认分支 */
    private String defaultBranchOf(String repoType, String owner, String repo)
            throws IOException, InterruptedException {
        if (!"github".equals(repoType)) {
            return switch (repoType) {
                case "gitee" -> getJson("https://gitee.com/api/v5/repos/" + owner + "/" + repo)
                        .path("default_branch").asText("master");
                default -> getJson("https://gitlab.com/api/v4/projects/"
                        + java.net.URLEncoder.encode(owner + "/" + repo, StandardCharsets.UTF_8).replace("+", "%20"))
                        .path("default_branch").asText("main");
            };
        }
        // GitHub：默认分支绝大多数是 main 或 master。
        // 先直接试 main 的目录接口，能用就省掉一次配额消耗；
        // 通则才去读仓库元信息，避免网络抖动时因一次请求超时导致整次扫描失败。
        for (String guess : new String[]{"main", "master"}) {
            try {
                String api = "https://api.github.com/repos/" + owner + "/" + repo
                        + "/contents/?ref=" + guess;
                if (getJson(api).isArray()) {
                    return guess;
                }
            } catch (BizException e) {
                // 该分支不存在（404）换下一个；限流（403/429）直接透出给用户
                if (e.getMessage() != null && e.getMessage().contains("限流")) {
                    throw e;
                }
            } catch (IOException e) {
                log.debug("分支探测失败：{} {}", guess, e.getMessage());
            }
        }
        // 兜底：读仓库元信息拿真实默认分支
        return getJson("https://api.github.com/repos/" + owner + "/" + repo)
                .path("default_branch").asText("main");
    }

    /** 读取单个原始文件 */
    private String readRawFile(String repoType, String owner, String repo, String branch, String path)
            throws IOException, InterruptedException {
        // GitHub 的 raw.githubusercontent.com 在本网络环境下实测常超时（>60s），
        // 改走 api.github.com 的 contents 接口，响应快且与仓库元信息同源
        if ("github".equals(repoType)) {
            String api = "https://api.github.com/repos/" + owner + "/" + repo + "/contents/"
                    + path + "?ref=" + branch;
            try {
                JsonNode node = getJson(api);
                String encoded = node.path("content").asText("");
                if (!encoded.isBlank()) {
                    String cleaned = encoded.replaceAll("\\s", "");
                    return new String(java.util.Base64.getDecoder().decode(cleaned),
                            StandardCharsets.UTF_8);
                }
            } catch (BizException | IllegalArgumentException e) {
                // 单文件读取失败返回 null，由调用方记入失败清单，不中断整批扫描
                log.debug("contents 读取失败：{} {}", path, e.getMessage());
                return null;
            }
        }
        String rawUrl = switch (repoType) {
            case "github" -> "https://raw.githubusercontent.com/" + owner + "/" + repo
                    + "/" + branch + "/" + path;
            case "gitee" -> "https://gitee.com/" + owner + "/" + repo + "/raw/" + branch + "/" + path;
            default -> "https://gitlab.com/" + owner + "/" + repo + "/-/raw/" + branch + "/" + path;
        };
        return getText(rawUrl);
    }

    /** 规范化的仓库页面地址（回显给前端做外链） */
    private String repositoryUrl(String repoType, String owner, String repo) {
        return switch (repoType) {
            case "github" -> "https://github.com/" + owner + "/" + repo;
            case "gitee" -> "https://gitee.com/" + owner + "/" + repo;
            default -> "https://gitlab.com/" + owner + "/" + repo;
        };
    }

    /* ============================================================
     * GitHub
     * ============================================================ */

    private McpImportDtos.RepoContext fetchGithub(String owner, String repo, String branch)
            throws IOException, InterruptedException {
        JsonNode meta = getJson("https://api.github.com/repos/" + owner + "/" + repo);
        String defaultBranch = branch == null ? meta.path("default_branch").asText("main") : branch;
        String description = meta.path("description").asText("");

        List<String> paths = new ArrayList<>();
        JsonNode tree = getJson("https://api.github.com/repos/" + owner + "/" + repo
                + "/git/trees/" + defaultBranch + "?recursive=1");
        for (JsonNode item : tree.path("tree")) {
            if ("blob".equals(item.path("type").asText())) {
                paths.add(item.path("path").asText());
            }
        }
        List<String> selected = selectFiles(paths);
        List<McpImportDtos.RepoFile> files = new ArrayList<>();
        int budget = MAX_TOTAL_CHARS;
        for (String p : selected) {
            String raw = getText("https://raw.githubusercontent.com/" + owner + "/" + repo
                    + "/" + defaultBranch + "/" + p);
            if (raw != null && !raw.isBlank() && budget > 0) {
                String content = raw.length() > MAX_FILE_CHARS ? raw.substring(0, MAX_FILE_CHARS) : raw;
                budget -= content.length();
                files.add(new McpImportDtos.RepoFile(p, content));
            }
        }
        return new McpImportDtos.RepoContext(
                "https://github.com/" + owner + "/" + repo, "github", owner, repo,
                defaultBranch, description, files);
    }

    /* ============================================================
     * Gitee
     * ============================================================ */

    private McpImportDtos.RepoContext fetchGitee(String owner, String repo, String branch)
            throws IOException, InterruptedException {
        JsonNode meta = getJson("https://gitee.com/api/v5/repos/" + owner + "/" + repo);
        String defaultBranch = branch == null ? meta.path("default_branch").asText("master") : branch;
        String description = meta.path("description").asText("");

        List<String> paths = new ArrayList<>();
        JsonNode tree = getJson("https://gitee.com/api/v5/repos/" + owner + "/" + repo
                + "/git/trees/" + defaultBranch + "?recursive=1");
        for (JsonNode item : tree.path("tree")) {
            if ("blob".equals(item.path("type").asText())) {
                paths.add(item.path("path").asText());
            }
        }
        List<String> selected = selectFiles(paths);
        List<McpImportDtos.RepoFile> files = new ArrayList<>();
        int budget = MAX_TOTAL_CHARS;
        for (String p : selected) {
            String raw = getText("https://gitee.com/" + owner + "/" + repo
                    + "/raw/" + defaultBranch + "/" + p);
            if (raw != null && !raw.isBlank() && budget > 0) {
                String content = raw.length() > MAX_FILE_CHARS ? raw.substring(0, MAX_FILE_CHARS) : raw;
                budget -= content.length();
                files.add(new McpImportDtos.RepoFile(p, content));
            }
        }
        return new McpImportDtos.RepoContext(
                "https://gitee.com/" + owner + "/" + repo, "gitee", owner, repo,
                defaultBranch, description, files);
    }

    /* ============================================================
     * GitLab
     * ============================================================ */

    private McpImportDtos.RepoContext fetchGitlab(String owner, String repo, String branch)
            throws IOException, InterruptedException {
        String projectPath = java.net.URLEncoder.encode(owner + "/" + repo,
                StandardCharsets.UTF_8).replace("+", "%20");
        JsonNode meta = getJson("https://gitlab.com/api/v4/projects/" + projectPath);
        String defaultBranch = branch == null ? meta.path("default_branch").asText("main") : branch;
        String description = meta.path("description").asText("");

        List<String> paths = new ArrayList<>();
        JsonNode tree = getJson("https://gitlab.com/api/v4/projects/" + projectPath
                + "/repository/tree?ref=" + java.net.URLEncoder.encode(defaultBranch, StandardCharsets.UTF_8)
                + "&recursive=true&per_page=100");
        for (JsonNode item : tree) {
            if ("blob".equals(item.path("type").asText())) {
                paths.add(item.path("path").asText());
            }
        }
        List<String> selected = selectFiles(paths);
        List<McpImportDtos.RepoFile> files = new ArrayList<>();
        int budget = MAX_TOTAL_CHARS;
        for (String p : selected) {
            String raw = getText("https://gitlab.com/" + owner + "/" + repo
                    + "/-/raw/" + defaultBranch + "/" + p);
            if (raw != null && !raw.isBlank() && budget > 0) {
                String content = raw.length() > MAX_FILE_CHARS ? raw.substring(0, MAX_FILE_CHARS) : raw;
                budget -= content.length();
                files.add(new McpImportDtos.RepoFile(p, content));
            }
        }
        return new McpImportDtos.RepoContext(
                "https://gitlab.com/" + owner + "/" + repo, "gitlab", owner, repo,
                defaultBranch, description, files);
    }

    /* ============================================================
     * 其他地址：按常见 raw 规则尽力抓取 README 与构建清单
     * ============================================================ */

    private McpImportDtos.RepoContext fetchOther(String url, String owner, String repo)
            throws IOException, InterruptedException {
        String base = url.replaceAll("/+$", "");
        List<McpImportDtos.RepoFile> files = new ArrayList<>();
        int budget = MAX_TOTAL_CHARS;
        // 常见 raw 路径规则依次尝试（Gitea/自建 GitLab/Bitbucket 等）
        List<String> rawPrefixes = List.of(
                base + "/raw/HEAD/",
                base + "/-/raw/HEAD/",
                base + "/raw/main/",
                base + "/raw/master/",
                base + "/-/raw/main/",
                base + "/-/raw/master/");
        List<String> wanted = List.of("README.md", "readme.md", "package.json", "pyproject.toml", "mcp.json");
        for (String name : wanted) {
            for (String prefix : rawPrefixes) {
                String raw = getText(prefix + name);
                if (raw != null && !raw.isBlank() && !raw.startsWith("<")) {
                    String content = raw.length() > MAX_FILE_CHARS ? raw.substring(0, MAX_FILE_CHARS) : raw;
                    budget -= content.length();
                    files.add(new McpImportDtos.RepoFile(name, content));
                    break;
                }
                if (budget <= 0) {
                    break;
                }
            }
        }
        // 上述规则未命中时直接抓取页面本身（自建 Git 服务首页通常含仓库描述）
        if (files.isEmpty()) {
            String page = getText(base);
            if (page != null && !page.isBlank()) {
                String stripped = stripHtml(page);
                files.add(new McpImportDtos.RepoFile("index.html（页面文本）",
                        stripped.length() > MAX_FILE_CHARS ? stripped.substring(0, MAX_FILE_CHARS) : stripped));
            }
        }
        return new McpImportDtos.RepoContext(base, "other", owner, repo, "", "", files);
    }

    /* ============================================================
     * 文件筛选与 HTTP 工具
     * ============================================================ */

    /**
     * 从仓库文件清单中挑选与分析相关的文件：
     * 关键文件优先，其余按工具关键词与代码扩展名补充。
     */
    List<String> selectFiles(List<String> paths) {
        List<String> selected = new ArrayList<>();
        // 1) 关键文件
        for (String p : paths) {
            String lower = p.toLowerCase(Locale.ROOT);
            if (KEY_FILES.contains(lower)) {
                selected.add(p);
            }
        }
        // 2) 工具相关源码
        for (String p : paths) {
            if (selected.size() >= MAX_FILES) {
                break;
            }
            if (selected.contains(p)) {
                continue;
            }
            String lower = p.toLowerCase(Locale.ROOT);
            boolean code = lower.endsWith(".py") || lower.endsWith(".ts") || lower.endsWith(".js")
                    || lower.endsWith(".java") || lower.endsWith(".go");
            boolean hinted = TOOL_HINTS.stream().anyMatch(lower::contains);
            if (code && hinted) {
                selected.add(p);
            }
        }
        // 3) 剩余源码兜底（保证有代码可分析）
        for (String p : paths) {
            if (selected.size() >= MAX_FILES) {
                break;
            }
            String lower = p.toLowerCase(Locale.ROOT);
            boolean code = lower.endsWith(".py") || lower.endsWith(".ts") || lower.endsWith(".js")
                    || lower.endsWith(".java") || lower.endsWith(".go");
            if (code && !selected.contains(p)) {
                selected.add(p);
            }
        }
        return selected.stream().limit(MAX_FILES).toList();
    }

    /** GET JSON 响应 */
    private JsonNode getJson(String url) throws IOException, InterruptedException {
        HttpRequest request = apiRequest(url).build();
        HttpResponse<String> response = httpClient.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() == 404) {
            throw BizException.notFound("仓库或文件不存在：" + url);
        }
        if (response.statusCode() == 403 || response.statusCode() == 429) {
            throw new BizException(502, "仓库平台限流或拒绝访问（HTTP " + response.statusCode()
                    + "），请稍后重试");
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new BizException(502, "仓库平台返回 HTTP " + response.statusCode());
        }
        return objectMapper.readTree(response.body());
    }

    /** GET 文本响应；404 返回 null（文件可能不存在，不视为错误） */
    private String getText(String url) throws IOException, InterruptedException {
        HttpRequest request = apiRequest(url)
                .header("Accept", "text/plain")
                .build();
        HttpResponse<String> response = httpClient.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return null;
        }
        return response.body();
    }

    /** 粗略去除 HTML 标签与脚本，提取可读文本 */
    private String stripHtml(String html) {
        return html.replaceAll("(?s)<script[\\s\\S]*?</script>", " ")
                .replaceAll("(?s)<style[\\s\\S]*?</style>", " ")
                .replaceAll("<[^>]+>", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }
}
