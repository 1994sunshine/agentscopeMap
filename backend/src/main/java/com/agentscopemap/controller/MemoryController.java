// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.controller;

import com.agentscopemap.domain.dto.MemoryRequest;
import com.agentscopemap.domain.dto.MemoryResponse;
import com.agentscopemap.security.AuthContext;
import com.agentscopemap.service.UserMemoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 多用户长期记忆管理 REST 控制器（按当前登录用户强隔离）。
 */
@Tag(name = "Memories", description = "用户跨会话长期记忆查询与管理接口")
@RestController
@RequestMapping("/api/v1/memories")
@RequiredArgsConstructor
public class MemoryController {

    private final UserMemoryService userMemoryService;

    /** 按可选分类与关键词查询当前用户的全部长期记忆 */
    @Operation(summary = "查询当前用户的长期记忆列表（支持按分类与关键词过滤）")
    @GetMapping
    public List<MemoryResponse> listMemories(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String keyword
    ) {
        return userMemoryService.listMemories(AuthContext.currentUserId(), category, keyword);
    }

    /** 新增一条长期记忆（同用户同分类同标题时自动覆盖更新） */
    @Operation(summary = "新增或覆盖更新一条长期记忆")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MemoryResponse createMemory(@Valid @RequestBody MemoryRequest request) {
        return userMemoryService.createOrUpsertMemory(AuthContext.currentUserId(), request);
    }

    /** 编辑当前用户拥有的指定长期记忆（越权抛 403） */
    @Operation(summary = "更新指定长期记忆")
    @PutMapping("/{memoryId}")
    public MemoryResponse updateMemory(
            @PathVariable Long memoryId,
            @Valid @RequestBody MemoryRequest request
    ) {
        return userMemoryService.updateMemory(AuthContext.currentUserId(), memoryId, request);
    }

    /** 删除当前用户拥有的单条长期记忆 */
    @Operation(summary = "删除单条长期记忆")
    @DeleteMapping("/{memoryId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMemory(@PathVariable Long memoryId) {
        userMemoryService.deleteMemory(AuthContext.currentUserId(), memoryId);
    }

    /** 清空当前用户的全部长期记忆 */
    @Operation(summary = "清空当前用户的全部长期记忆")
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clearMemories() {
        userMemoryService.clearMemories(AuthContext.currentUserId());
    }
}
