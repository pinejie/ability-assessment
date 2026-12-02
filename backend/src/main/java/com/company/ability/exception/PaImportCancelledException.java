package com.company.ability.exception;

/**
 * 导入被用户取消。
 *
 * <p>刻意用 {@link RuntimeException} 而不是 {@code BusinessException}：
 * 这条异常要在模型调用链里一路往上穿（{@code PaImportAiClient} 的重试循环、
 * {@code PaImportStructureAi} 的降级 catch），任何一层把它当成「这次调用失败、
 * 降级继续」都会让取消失效 —— 用户点了取消，后台还在一张表一张表地读。</p>
 *
 * <p>所以它虽然也是 RuntimeException，但语义上<b>不是错误</b>：
 * 调用方只负责让它继续往上走，不用记录、不用提示、不用写会话状态。</p>
 */
public class PaImportCancelledException extends RuntimeException {

    public PaImportCancelledException() {
        // 不需要堆栈：每张表、每次重试都会抛一次，堆栈只会刷满日志
        super("导入已取消", null, false, false);
    }
}
