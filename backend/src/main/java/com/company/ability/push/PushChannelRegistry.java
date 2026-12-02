package com.company.ability.push;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 推送渠道注册表：按 {@code channelType} 找到实现。
 *
 * <p>照 {@code IdentityProviderRegistry} 那套做：Spring 自动收集全部 {@link PushChannel}，
 * 新增渠道只要标 {@code @Component}。类型重复启动即失败 —— 那种错不报的话，
 * 库里的 channel 值会随机落到两个实现之一，排查起来非常费劲。</p>
 *
 * <p><b>没有实现就不再是可选渠道</b>：库里可能存着 {@code dingtalk}（老配置页上有这个选项），
 * 但今天没有对应实现。这种行不该在页面上表现为「配好了」，而应当明确报「渠道未实现」。</p>
 */
@Slf4j
@Component
public class PushChannelRegistry {

    private final Map<String, PushChannel> channels = new LinkedHashMap<>();

    public PushChannelRegistry(List<PushChannel> found) {
        for (PushChannel c : found) {
            PushChannel prev = channels.put(c.channelType(), c);
            if (prev != null) {
                throw new IllegalStateException("PushChannel 类型重复：" + c.channelType()
                        + "（" + prev.getClass().getSimpleName() + " 与 " + c.getClass().getSimpleName() + "）");
            }
        }
        log.info("PushChannel 注册完成：{}", new TreeSet<>(channels.keySet()));
    }

    /**
     * 按类型取实现。
     *
     * @return 实现；该类型没有实现时返回 null（调用方据此跳过入队并记日志，
     *         不抛异常 —— 推送失败不该让发任务失败）
     */
    public PushChannel find(String channelType) {
        return channelType == null ? null : channels.get(channelType.trim());
    }

    /** 已实现的类型，供配置页下拉与保存校验使用 */
    public Set<String> supportedTypes() {
        return new TreeSet<>(channels.keySet());
    }

    /** 全部实现（配置页要一次性拿到每个渠道的形态） */
    public Map<String, PushChannel> all() {
        return Map.copyOf(channels);
    }
}
