package com.pms.finance.platform;

import java.util.List;
import java.util.function.Function;

/** One page of a list: the items, the page asked for, and how many items there are in all. */
public record PageResult<T>(List<T> items, int page, int size, long total) {

    public static int limit(Integer size) {
        return size == null ? 50 : Math.max(1, Math.min(500, size));
    }

    public static int offset(Integer page, Integer size) {
        return Math.max(0, page == null ? 0 : page) * limit(size);
    }

    public <R> PageResult<R> map(Function<T, R> fn) {
        return new PageResult<>(items.stream().map(fn).toList(), page, size, total);
    }
}
