package org.crawler.flow.core.render;
import java.util.*;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
/** 渲染驱动选择：节点指定 > 全局配置 crawler.render.driver；playwright 不可用时回退 http 并告警。 */
@Service
public class RenderService {
    private static final Logger log=LoggerFactory.getLogger(RenderService.class);
    private final List<RenderDriver> drivers;
    @Value("${crawler.render.driver:auto}") private String configuredDriver;
    @Value("${crawler.render.headless:true}") private boolean headless;
    @Value("${crawler.render.executable-path:}") private String executablePath;
    public RenderService(List<RenderDriver> drivers){this.drivers=drivers;}
    public RenderResult render(RenderOptions o) throws Exception {
        o.headless=headless; if(StringUtils.isBlank(o.executablePath)) o.executablePath=executablePath;
        if (o.context != null && o.context.isTrial()) {
            if (o.requireDynamic) throw new IllegalArgumentException("安全试跑不执行浏览器 JavaScript");
            // A custom render driver with name=http still has unverified effects.
            RenderDriver driver = drivers.stream()
                    .filter(d -> org.springframework.aop.support.AopUtils.getTargetClass(d) == HttpRenderDriver.class)
                    .findFirst().orElseThrow(() -> new IllegalStateException("安全试跑缺少内置静态 HTTP 渲染驱动"));
            return driver.render(o);
        }
        String want=StringUtils.defaultIfBlank(o.driver,"auto");
        if("auto".equalsIgnoreCase(want)) want=o.requireDynamic?"playwright":StringUtils.defaultIfBlank(configuredDriver,"auto");
        RenderDriver chosen=null;
        if("playwright".equalsIgnoreCase(want)||"auto".equalsIgnoreCase(want)){
            chosen=drivers.stream().filter(d->"playwright".equals(d.name())&&d.available()).findFirst().orElse(null);
            if(chosen==null && "playwright".equalsIgnoreCase(want))
                chosen=drivers.stream().filter(d->"isolated".equals(d.name())&&d.available()).findFirst().orElse(null);
            if(chosen==null && !o.requireDynamic && "playwright".equalsIgnoreCase(want))
                log.warn("render-driver=playwright 但 Playwright 未安装，回退 http 静态抓取（不执行 JS）");
        }
        if(chosen==null && o.requireDynamic)
            throw new IllegalStateException("此节点要求执行 JS，请选择 Playwright 并确认浏览器驱动可用");
        if(chosen==null) chosen=drivers.stream().filter(d->"http".equals(d.name())).findFirst()
            .orElseThrow(()->new IllegalStateException("无可用渲染驱动"));
        log.info("渲染使用驱动 {}",chosen.name());
        return chosen.render(o);
    }
    public boolean playwrightAvailable(){
        return drivers.stream().anyMatch(d->Set.of("playwright","isolated").contains(d.name())&&d.available());
    }
}
