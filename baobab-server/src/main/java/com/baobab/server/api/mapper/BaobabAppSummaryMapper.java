package com.baobab.server.api.mapper;

import com.baobab.core.module.BaobabAppManifest;
import com.baobab.server.api.dto.BaobabAppSummaryResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * Maps internal app manifests to stable API-facing summaries.
 */
@Mapper(componentModel = "spring")
public interface BaobabAppSummaryMapper {

    @Mapping(target = "appId", source = "appId")
    @Mapping(target = "appName", source = "appName")
    @Mapping(target = "appLabel", source = "appLabel")
    BaobabAppSummaryResponse toResponse(BaobabAppManifest manifest);
}

