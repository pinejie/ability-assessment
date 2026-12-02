package com.engine.rj.common.util;

import org.apache.commons.lang3.StringUtils;

import weaver.monitor.cache.CacheFactory;

/**
 * 清除泛微指定表的缓存。
 *
 * <p><b>为什么需要它</b>：泛微对表读写有一层表级缓存，用来在同一个请求内避免重复取数。
 * 但 {@code uf_push_msg} 是<b>外部系统写入、泛微任务读取</b>的队列表 ——
 * 写入方（测评后端）绕过了泛微的持久层，泛微这边的缓存不会被它失效。
 * 结果就是任务每分钟照常执行、{@code executeQuery} 照常返回 true，
 * 读到的却始终是缓存里的旧结果：待发消息永远取不到。</p>
 *
 * <p>2026-11-27 实案：新泛微里队列堆积 17 小时，任务日志显示「取到待发消息 0 条」，
 * 而表里明明有 {@code status=0} 的行。加上本类后恢复正常。</p>
 *
 * <p<b>注意 {@link CacheFactory} 是泛微自带包里的类</b>，不在本仓库的编译依赖里，
 * 只能在服务器上用真实的 {@code WEB-INF/lib} 编译。调用方必须对
 * {@link NoClassDefFoundError} 等 {@link Throwable} 做兜底 ——
 * 缺这个包时应当退化成「不刷缓存、照常发送」，而不是让整个任务起不来。</p>
 */
public final class CleanTablesCacheUtils {

    private CleanTablesCacheUtils() {
    }

    /**
     * 刷新指定表的缓存。
     *
     * @param updateTableCache 表名，不区分大小写；空白串直接忽略
     */
    public static void cacheTablerefresh(String updateTableCache) {
        if (StringUtils.isBlank(updateTableCache)) {
            return;
        }
        // 泛微的缓存 key 一律小写，传进来大写表名会命中不了
        String tableKey = updateTableCache.trim().toLowerCase();
        CacheFactory.getInstance().removeCache(new String[]{tableKey});
    }
}
