package com.omnisynth.knowledge.source;

import com.omnisynth.knowledge.KnowledgeDtos;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 本地上传数据源适配器（T-M17-08 默认通道）。
 *
 * <p>把「本地上传」也纳入数据源体系，保证知识库入口统一：
 * 前端只需判断 {@code sourceCode}，无需为「上传」单独写分支。</p>
 *
 * <p>本适配器不提供远程条目列表（文件由用户直接选择），
 * {@link #list(Map)} 返回空列表，{@link #fetch} 不对外使用。</p>
 */
@Component
public class LocalUploadSourceAdapter implements SourceAdapter {

    @Override
    public String code() {
        return "local";
    }

    @Override
    public String name() {
        return "本地上传";
    }

    @Override
    public String description() {
        return "直接从本机选择文件上传，支持 PDF / Word / Excel / PPT / 网页 / 文本";
    }

    @Override
    public List<KnowledgeDtos.SourceParam> params() {
        return List.of();
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public List<KnowledgeDtos.SourceItem> list(Map<String, String> params) {
        return List.of();
    }

    @Override
    public KnowledgeDtos.ParsedContent fetch(String itemId, Map<String, String> params) {
        // 本地上传的文件在入库接口里已直接携带字节，不经过条目拉取
        throw com.omnisynth.common.BizException.badRequest("本地上传请直接提交文件，不支持按条目拉取");
    }
}
