package com.omnisynth.workspace;

import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * MinIO（S3 兼容）存储实现（M1 / T-M1-07 的生产后端）。
 *
 * <p>为避免引入额外的 SDK 依赖，这里直接使用 MinIO 的 S3 兼容 HTTP 接口：
 * 对象路径为 {@code <endpoint>/<bucket>/<key>}。生产环境通常前置网关完成签名鉴权，
 * 若 MinIO 开启了签名校验，可通过 {@code omnisynth.workspace.endpoint} 指向
 * 内部网关地址，由网关注入 AccessKey 签名（与一期其他对象存储接入方式一致）。</p>
 *
 * <p>不可用时 {@link #available()} 返回 false，{@code WorkspaceService} 自动降级
 * {@link LocalWorkspaceStorage}，并在接口返回中明确标注降级（PRD 附录 E）。</p>
 */
@Component
public class MinioWorkspaceStorage implements WorkspaceStorage {

    private static final Logger log = LoggerFactory.getLogger(MinioWorkspaceStorage.class);

    private final OmniProperties properties;
    private final HttpClient client;

    public MinioWorkspaceStorage(OmniProperties properties) {
        this.properties = properties;
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    @Override
    public String backend() {
        return "MINIO";
    }

    @Override
    public boolean available() {
        String endpoint = properties.getWorkspace().getEndpoint();
        if (endpoint == null || endpoint.isBlank()) {
            return false;
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint + "/minio/health/live"))
                    .timeout(Duration.ofSeconds(3)).GET().build();
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            return response.statusCode() == 200;
        } catch (Exception e) {
            log.debug("MinIO 健康探测失败，将降级本地存储：{}", e.getMessage());
            return false;
        }
    }

    @Override
    public void put(String key, InputStream content, long size, String contentType) {
        HttpRequest request = build(key)
                .header("Content-Type", contentType == null ? "application/octet-stream" : contentType)
                .PUT(HttpRequest.BodyPublishers.ofInputStream(() -> content)).build();
        send(request, "写入");
    }

    @Override
    public InputStream get(String key) {
        HttpRequest request = build(key).GET().build();
        try {
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() == 404) {
                throw BizException.notFound("对象不存在：" + key);
            }
            if (response.statusCode() >= 300) {
                throw new BizException(500, "对象读取失败：HTTP " + response.statusCode());
            }
            return response.body();
        } catch (IOException e) {
            throw new BizException(500, "对象读取失败：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(500, "对象读取被中断");
        }
    }

    @Override
    public void delete(String key) {
        HttpRequest request = build(key).DELETE().build();
        try {
            client.send(request, HttpResponse.BodyHandlers.discarding());
        } catch (IOException | InterruptedException e) {
            // 删除幂等：失败只记录，由补偿任务重试（与 T-M17-13 同模式）
            log.warn("对象删除失败，等待补偿：{}（{}）", key, e.getMessage());
        }
    }

    @Override
    public boolean exists(String key) {
        HttpRequest request = build(key).method("HEAD", HttpRequest.BodyPublishers.noBody()).build();
        try {
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            return response.statusCode() == 200;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    @Override
    public String description() {
        return "MinIO 对象存储（" + properties.getWorkspace().getEndpoint() + " / "
                + properties.getWorkspace().getBucket() + "）";
    }

    private HttpRequest.Builder build(String key) {
        String endpoint = properties.getWorkspace().getEndpoint();
        String bucket = properties.getWorkspace().getBucket();
        if (endpoint == null || endpoint.isBlank()) {
            throw new BizException(500, "对象存储未配置，无法操作：" + key);
        }
        return HttpRequest.newBuilder(URI.create(endpoint + "/" + bucket + "/" + key))
                .timeout(Duration.ofSeconds(30));
    }

    private void send(HttpRequest request, String action) {
        try {
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() >= 300) {
                throw new BizException(500, "对象" + action + "失败：HTTP " + response.statusCode());
            }
        } catch (IOException e) {
            throw new BizException(500, "对象" + action + "失败：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(500, "对象" + action + "被中断");
        }
    }
}
