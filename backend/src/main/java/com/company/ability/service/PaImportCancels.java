package com.company.ability.service;

import com.company.ability.exception.PaImportCancelledException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 导入会话的取消标记。
 *
 * <p><b>为什么需要它</b>：一次导入最长的等待不是读 Excel，而是模型调用 ——
 * 单次读超时 120 秒、重试 3 次，光一张表就能卡 6 分钟。这期间会话处于「忙」，
 * 用户既不能重新上传也不能放弃，页面上只有一个转圈（2026-12-01 线上实测 6 分 07 秒）。
 * 取消必须能真的让后台停下来，否则取消只是把界面清了，线程还占着那张只有 2 个线程的池子，
 * 用户紧接着传的下一份文件会排在它后面继续等。</p>
 *
 * <p><b>为什么是内存标记而不是库里的状态</b>：被取消的会话行会直接删掉（放弃 = 不留痕迹），
 * 没有地方写「已取消」。而且标记只在「本进程有线程在跑」时有意义 ——
 * 进程重启后线程本来就没了，由 {@code PaImportJobRecovery} 的启动兜底处理。</p>
 *
 * <p><b>为什么要 ThreadLocal 记当前会话</b>：取消检查要下沉到 {@code PaImportAiClient}
 * 的重试循环里（否则一次 120 秒的读超时期间无法响应取消），而那一层拿不到 sessionKey。
 * 由异步任务在入口用 {@link #enter} 标上，模型客户端用 {@link #checkRunning} 就地查。</p>
 */
@Slf4j
@Component
public class PaImportCancels {

    /** sessionKey → 打标记的时间戳（毫秒），用于兜底清理没人认领的残留标记 */
    private final Map<String, Long> cancelled = new ConcurrentHashMap<>();

    /** 当前线程正在跑哪个会话的异步任务。不是异步任务线程时为空 */
    private static final ThreadLocal<String> RUNNING = new ThreadLocal<>();

    /** 用户点了取消 */
    public void cancel(String sessionKey) {
        cancelled.put(sessionKey, System.currentTimeMillis());
        log.info("导入会话标记取消 sessionKey={}", sessionKey);
    }

    public boolean isCancelled(String sessionKey) {
        return sessionKey != null && cancelled.containsKey(sessionKey);
    }

    /** 异步任务收尾：撤掉自己的标记，别让它留到下一次同名会话（sessionKey 是 UUID，实际不会重名，只是不留垃圾） */
    public void done(String sessionKey) {
        if (sessionKey != null) {
            cancelled.remove(sessionKey);
        }
    }

    /** 进入一个异步任务：登记当前线程跑的是哪个会话 */
    public static void enter(String sessionKey) {
        RUNNING.set(sessionKey);
    }

    public static void exit() {
        RUNNING.remove();
    }

    /**
     * 就地检查：当前线程跑的会话若已被取消，抛 {@link PaImportCancelledException} 打断。
     *
     * <p>不在异步任务线程里（RUNNING 为空）时什么都不做 —— 同步路径没有可取消的东西。</p>
     */
    public void checkRunning() {
        String key = RUNNING.get();
        if (key != null && cancelled.containsKey(key)) {
            throw new PaImportCancelledException();
        }
    }

    /**
     * 清理残留标记。
     *
     * <p>正常路径上标记由异步任务自己的 {@code done()} 撤掉。残留只出现在
     * 「任务已经跑完/根本没起来，用户才点取消」这种时序上 —— 标记没人消费，
     * 会一直留在内存里。按时间兜底清掉，不做精确追踪（为了这点内存写一套引用计数不值当）。</p>
     *
     * @param olderThanMs 早于这个时长的标记直接丢弃
     * @return 清掉的条数
     */
    public int purge(long olderThanMs) {
        long deadline = System.currentTimeMillis() - olderThanMs;
        int before = cancelled.size();
        cancelled.entrySet().removeIf(e -> e.getValue() < deadline);
        return before - cancelled.size();
    }
}
