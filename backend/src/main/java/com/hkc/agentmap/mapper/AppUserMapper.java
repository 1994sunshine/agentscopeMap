// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.hkc.agentmap.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hkc.agentmap.domain.entity.AppUser;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户表（{@code app_user}）MyBatis-Plus Mapper。
 */
@Mapper
public interface AppUserMapper extends BaseMapper<AppUser> {
}
