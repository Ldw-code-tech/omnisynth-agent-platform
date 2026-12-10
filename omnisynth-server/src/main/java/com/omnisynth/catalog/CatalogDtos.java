package com.omnisynth.catalog;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 组件中心与原子库 DTO。
 */
public final class CatalogDtos {

    private CatalogDtos() {
    }

    public record ComponentView(
            String id,
            String name,
            String category,
            String version,
            String description,
            List<String> dependencies,
            long calls,
            double successRate,
            String status,
            String updatedAt
    ) {
    }

    public record ComponentRequest(
            @NotBlank @Size(max = 120) String name,
            @NotBlank String category,
            @Size(max = 16) String version,
            @Size(max = 500) String description,
            List<String> dependencies,
            String status,
            Long calls,
            Double successRate
    ) {
    }

    public record AtomView(
            String id,
            String name,
            String category,
            String engine,
            String description,
            String version,
            long calls,
            long p95,
            double successRate,
            String status,
            String updatedAt
    ) {
    }

    public record AtomRequest(
            @NotBlank @Size(max = 120) String name,
            @NotBlank String category,
            @Size(max = 80) String engine,
            @Size(max = 500) String description,
            @Size(max = 16) String version,
            String status,
            Long calls,
            Long p95,
            Double successRate
    ) {
    }

    public record StatsView(long components, long atoms, long online, long calls) {
    }
}
