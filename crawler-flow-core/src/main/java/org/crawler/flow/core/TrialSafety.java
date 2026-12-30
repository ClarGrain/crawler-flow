package org.crawler.flow.core;

import java.util.Locale;
import java.util.Set;
import org.crawler.flow.core.executor.shape.*;
import org.crawler.flow.executor.ShapeExecutor;
import org.springframework.aop.support.AopUtils;

/** Trial execution is fail-closed for extension nodes: registering a shape name is not enough
 * to establish that its implementation is side-effect-free. */
public final class TrialSafety {
    private TrialSafety() {}
    private static final Set<Class<?>> BUILTINS = Set.of(
            StartExecutor.class, ConditionExecutor.class, DelayExecutor.class,
            DedupExecutor.class, FieldMapExecutor.class, FunctionExecutor.class,
            ListToolsExecutor.class, OutputExecutor.class, PaginationExecutor.class,
            ProcessExecutor.class, RegexExtractExecutor.class, RowExtractExecutor.class,
            TransformExecutor.class, VariableExecutor.class, RequestExecutor.class,
            JsonApiExecutor.class, ExecuteSQLExecutor.class, RenderExecutor.class,
            AiExecutor.class, AttachmentExecutor.class, ChannelNotifyExecutor.class,
            WorkbookExecutor.class, ExportExecutor.class, WebhookExecutor.class);

    public static void requireBuiltin(ShapeExecutor executor) {
        if (!BUILTINS.contains(AopUtils.getTargetClass(executor))) {
            throw new IllegalArgumentException("安全试跑不执行未经验证的扩展节点，未运行：" + AopUtils.getTargetClass(executor).getSimpleName());
        }
    }

    /** Trial HTTP allows retrieval only. A normal GET may still cause server-side logging. */
    public static void requireReadMethod(String method) {
        String normalized = method == null || method.isBlank() ? "GET" : method.trim().toUpperCase(Locale.ROOT);
        if (!"GET".equals(normalized) && !"HEAD".equals(normalized)) {
            throw new IllegalArgumentException("安全试跑仅允许 GET/HEAD，不发送 " + normalized + " 请求");
        }
    }
}
