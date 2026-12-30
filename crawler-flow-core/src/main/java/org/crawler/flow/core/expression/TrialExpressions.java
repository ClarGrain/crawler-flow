package org.crawler.flow.core.expression;

import java.lang.reflect.Member;
import java.util.Set;
import org.crawler.flow.ExpressionHolder;
import org.crawler.flow.core.executor.function.*;
import org.crawler.flow.core.executor.function.extension.*;
import org.crawler.flow.core.io.HttpResponse;
import org.crawler.flow.core.render.RenderedResponse;

public final class TrialExpressions {
    private TrialExpressions() {}
    private static final Set<Class<?>> BUILTINS = Set.of(
            Base64FunctionExecutor.class, DateFunctionExecutor.class, ExtractFunctionExecutor.class,
            FileFunctionExecutor.class, JsonFunctionExecutor.class, ListFunctionExecutor.class,
            RandomFunctionExecutor.class, StringFunctionExecutor.class, UrlFunctionExecutor.class,
            ArrayFunctionExtension.class, DateFunctionExtension.class, ElementFunctionExtension.class,
            ElementsFunctionExtension.class, ListFunctionExtension.class, ObjectFunctionExtension.class,
            ResponseFunctionExtension.class, StringFunctionExtension.class);

    public static boolean builtin(Class<?> cls) { return BUILTINS.contains(cls); }

    private static boolean safeValueType(Class<?> cls) {
        if (cls == HttpResponse.class || cls == RenderedResponse.class ||
                cls == org.crawler.flow.io.CrawlerResponse.class) return true;
        String name = cls.getName();
        return name.equals("java.lang.String") || name.equals("java.lang.StringBuilder") ||
                name.equals("java.lang.Boolean") || name.equals("java.lang.Character") ||
                name.equals("java.lang.Number") || name.equals("java.lang.Integer") ||
                name.equals("java.lang.Long") || name.equals("java.lang.Double") ||
                name.equals("java.lang.Float") || name.equals("java.lang.Short") ||
                name.equals("java.lang.Byte") ||
                name.startsWith("java.math.") || name.startsWith("java.time.") ||
                (name.startsWith("java.util.") && (
                        java.util.Collection.class.isAssignableFrom(cls) ||
                        java.util.Map.class.isAssignableFrom(cls) ||
                        java.util.Date.class.isAssignableFrom(cls))) ||
                name.equals("com.alibaba.fastjson2.JSONObject") ||
                name.equals("com.alibaba.fastjson2.JSONArray") ||
                name.startsWith("org.jsoup.nodes.") || name.startsWith("org.jsoup.select.");
    }

    /** Check at invocation (not lookup), including cached expression descriptors. */
    public static void requireSafe(Member member) {
        if (!ExpressionHolder.isTrialMode()) return;
        Class<?> cls = member.getDeclaringClass();
        // Built-in expression functions are a public API. Private helpers may create
        // files or access internal state and were never part of that API.
        boolean allowedBuiltin = builtin(cls) && member instanceof java.lang.reflect.Method
                && java.lang.reflect.Modifier.isPublic(member.getModifiers());
        if ((!allowedBuiltin && !safeValueType(cls)) || "getClass".equals(member.getName())) {
            throw new IllegalArgumentException("安全试跑不调用未经验证的对象成员：" + member.getName());
        }
    }
}
