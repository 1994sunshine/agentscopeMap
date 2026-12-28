// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.agentscopemap.domain.entity.UserMemory;
import org.apache.ibatis.annotations.Mapper;

/** 用户长期记忆表（{@code user_memory}）MyBatis-Plus 数据访问接口 */
@Mapper
public interface UserMemoryMapper extends BaseMapper<UserMemory> {
}
