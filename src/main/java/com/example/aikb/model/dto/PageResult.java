package com.example.aikb.model.dto;

import java.util.List;

/**
 * 通用分页结果。
 */
public record PageResult<T>(List<T> records, long total, long page, long size) {
}
