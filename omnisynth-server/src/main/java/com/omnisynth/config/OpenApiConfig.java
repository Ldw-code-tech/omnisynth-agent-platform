package com.omnisynth.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI 文档配置（T-M11-04）。
 *
 * <p>外部接入方最关心的是「渠道嵌入」链路：渠道配置、免费配置读取与对话问答。
 * 这里统一声明 Bearer 鉴权方案，供 Swagger UI 的 Authorize 按钮使用；
 * 匿名渠道接口（{@code /api/v1/public/**}）在文档中标注无需鉴权。</p>
 */
@Configuration
public class OpenApiConfig {

    private static final String BEARER = "bearerAuth";

    @Bean
    public OpenAPI omniOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("万象智合 OmniSynth 开放接口")
                        .version("2.7.0")
                        .description("渠道发布、对话问答与开发者平台接口。渠道嵌入接口使用 AppKey 鉴权，"
                                + "需在请求头或请求体中携带渠道所属应用的 AppKey，并按域名白名单校验 Origin。")
                        .contact(new Contact().name("OmniSynth 平台团队")))
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }
}
