// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.config;

import lombok.extern.slf4j.Slf4j;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.postgresql.util.PGobject;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;

/**
 * MyBatis JSONB 字段类型处理器：
 * 在 PostgreSQL 环境下封装为 {@link PGobject}（type="jsonb"）写入 JSONB 列；
 * 在 H2 单元测试环境下自动降级为普通 VARCHAR/TEXT 字符串，确保一套实体同时兼容生产与测试库。
 */
@Slf4j
public class JsonbStringTypeHandler extends BaseTypeHandler<String> {

    /** 写入非空 JSON 字符串：PostgreSQL 驱动封装为 {@code PGobject(jsonb)}，H2 等库直接按文本写入 */
    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, String parameter, JdbcType jdbcType) throws SQLException {
        String driverName = "";
        try {
            driverName = ps.getConnection().getMetaData().getDatabaseProductName();
        } catch (Exception ex) {
            log.debug("Unable to inspect database product name, falling back to string parameter: {}", ex.getMessage());
        }
        if (driverName != null && driverName.toLowerCase().contains("postgres")) {
            PGobject pgObject = new PGobject();
            pgObject.setType("jsonb");
            pgObject.setValue(parameter);
            ps.setObject(i, pgObject);
        } else {
            ps.setString(i, parameter);
        }
    }

    /** 重写参数写入入口：空值使用 {@link Types#OTHER} 兼容 PostgreSQL JSONB 列置空 */
    @Override
    public void setParameter(PreparedStatement ps, int i, String parameter, JdbcType jdbcType) throws SQLException {
        if (parameter == null) {
            ps.setNull(i, Types.OTHER);
        } else {
            setNonNullParameter(ps, i, parameter, jdbcType);
        }
    }

    /** 按列名读取 JSONB/文本字段字符串 */
    @Override
    public String getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return rs.getString(columnName);
    }

    /** 按列索引读取 JSONB/文本字段字符串 */
    @Override
    public String getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return rs.getString(columnIndex);
    }

    /** 从存储过程结果按列索引读取 JSONB/文本字段字符串 */
    @Override
    public String getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return cs.getString(columnIndex);
    }
}
