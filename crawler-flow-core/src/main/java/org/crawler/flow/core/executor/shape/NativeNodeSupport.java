package org.crawler.flow.core.executor.shape;
import org.crawler.flow.model.Shape;
/** Shared metadata and literal variable-name validation for local-only nodes. */
final class NativeNodeSupport {
    private NativeNodeSupport(){}
    static Shape shape(String name,String title){Shape shape=new Shape();shape.setName(name);shape.setLabel(title);shape.setTitle(title);shape.setImage("resources/orbit.svg");return shape;}
    static String target(String value,String fallback){String result=value==null||value.isBlank()?fallback:value.trim();if(!result.matches("[\\p{L}_][\\p{L}\\p{N}_]{0,63}"))throw new IllegalArgumentException("目标变量需由字母、数字或下划线组成，且不以数字开头");return result;}
}
