package com.crawler.flow.core.service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * CI 应用 Docker Compose 冷启动验证（仅 GitHub Actions build job 经
 * ci-mysql-verify profile 的第二个 exec 执行触发，本地 mvn package 不跑）：
 * 全新数据卷下 docker compose up -d --build，验镜像构建、MySQL 初始化脚本
 * 自动导入（表数 + sp_flow 种子行）、app 依赖健康检查启动、登录页可达、
 * 未登录访问首页跳登录/流程列表 401（auth 默认开启，证明应用与拦截器已起）、
 * 容器 health=healthy。
 * 端口用 18088/13307 避开 runner 占用；结束必 down -v 清卷，不留状态。
 * 注：Dockerfile 内 mvn package 无 GITHUB_ACTIONS 环境，不会递归触发本验证。
 * 任一断言失败退出码=1，失败行同步发 GitHub 注解便于公开核对。
 */
public class CiComposeVerifyMain {

    static final int APP_PORT = 18088;
    static final String PASSWORD = "ci_compose_verify";
    static int passed;
    static int failed;
    static Path root;

    public static void main(String[] args) throws Exception {
        annotateFailures();
        try {
            root = locateRoot();
            check("定位 docker-compose.yml", root != null, String.valueOf(root));
            if (root == null) {
                System.exit(1);
            }
            compose(List.of("down", "-v", "--remove-orphans"), true);
            // compose.yml 固定 container_name/卷名：清掉同名残留，保证真冷启动（CI runner 上无副作用）
            capture(List.of("docker", "rm", "-f", "crawler-flow-frontend", "crawler-flow-app", "crawler-flow-mysql"));
            capture(List.of("docker", "volume", "rm", "-f", "crawler-flow-mysql-data"));
            int rc = compose(List.of("up", "-d", "--build"), false);
            check("compose up -d --build 冷启动", rc == 0, "rc=" + rc);
            if (rc == 0) {
                // auth 默认开启：登录页静态资源免登录 200；首页未登录 302 跳登录页；
                // /crawler/list 未登录 401。DB 连通由 checkTables 的种子行数证明。
                checkHttp("/login.html", "登录页可达（app 已启动）", 200);
                checkHttp("/", "前端首页可达", 200);
                checkHttp("/editor.html", "兼容画布页面可达", 200);
                checkHttp("/health/ready", "经前端代理后端就绪", 200);
                checkHttp("/crawler/list", "流程列表未登录 401（拦截器生效）", 401);
                checkTables();
                checkHealthy();
                checkLoginAndSeedFlows("冷启动");
                String marker=java.util.UUID.randomUUID().toString();
                String written=capture(List.of("docker","exec","crawler-flow-app","sh","-c",
                    "printf '%s' "+marker+" > /app/artifacts/.ci-persistence-probe && cat /app/artifacts/.ci-persistence-probe"));
                check("非 root 应用可以写入附件数据卷",marker.equals(written.strip()),written.strip());
                int rc2 = compose(List.of("restart", "app"), false);
                check("app 容器重启", rc2 == 0, "rc=" + rc2);
                if (rc2 == 0) {
                    checkHttp("/login.html", "重启后登录页可达", 200);
                    checkHttp("/health/ready", "重启后后端重新就绪", 200);
                    checkTables();
                    checkLoginAndSeedFlows("重启后");
                    int recreated=compose(List.of("up","-d","--no-deps","--force-recreate","app"),false);
                    check("重建应用容器",recreated==0,"rc="+recreated);
                    if(recreated==0){
                        checkHttp("/login.html","重建后登录页可达",200);
                        String persisted=capture(List.of("docker","exec","crawler-flow-app","cat","/app/artifacts/.ci-persistence-probe"));
                        check("重建容器后附件仍保留",marker.equals(persisted.strip()),persisted.strip());
                    }
                }
            }
        } catch (Throwable t) {
            failed++;
            System.out.println("[FAIL] CiComposeVerifyMain 异常 | " + t);
            t.printStackTrace(System.out);
        } finally {
            if (root != null) {
                if (failed > 0) {
                    String logs = capture(List.of("docker", "logs", "--tail", "80", "crawler-flow-app"));
                    System.out.println("---- app logs ----\n" + logs);
                    logs.lines().filter(l -> l.contains("ERROR") || l.contains("Exception")
                                    || l.contains("Caused by") || l.contains("Started")
                                    || l.contains("APPLICATION FAILED"))
                            .limit(12)
                            .forEach(l -> System.out.println("[FAIL] app-log: " + l.trim()));
                    compose(List.of("ps"), false);
                }
                compose(List.of("down", "-v", "--remove-orphans"), true);
            }
        }
        System.out.println("==== CiComposeVerifyMain SUMMARY passed=" + passed
                + " failed=" + failed);
        System.exit(failed == 0 ? 0 : 1);
    }

    static Path locateRoot() {
        for (String rel : List.of(".", "..", "../..", "../../..")) {
            Path p = Path.of(rel).toAbsolutePath().normalize();
            if (Files.exists(p.resolve("docker-compose.yml"))
                    && Files.exists(p.resolve("crawler-flow-backend/Dockerfile"))) {
                return p;
            }
        }
        return null;
    }

    static int compose(List<String> args, boolean quiet) {
        List<String> cmd = new ArrayList<>(List.of(
                "docker", "compose", "-p", "gf-ci", "-f",
                root.resolve("docker-compose.yml").toString()));
        cmd.addAll(args);
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd).directory(root.toFile());
            pb.environment().putAll(Map.of(
                    "APP_PORT", String.valueOf(APP_PORT),
                    "MYSQL_PORT", "13307",
                    "DB_PASSWORD", PASSWORD));
            if (quiet) {
                pb.redirectErrorStream(true);
                Process p = pb.start();
                p.getInputStream().readAllBytes();
                return p.waitFor();
            }
            return pb.inheritIO().start().waitFor();
        } catch (Exception e) {
            System.out.println("[FAIL] docker compose " + args + " | " + e);
            return -1;
        }
    }

    static void checkHttp(String path, String label, int... accepted) throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).build();
        long deadline = System.currentTimeMillis() + 240_000;
        String detail = "未响应";
        while (System.currentTimeMillis() < deadline) {
            try {
                HttpResponse<String> r = client.send(
                        HttpRequest.newBuilder(URI.create(
                                        "http://127.0.0.1:" + APP_PORT + path))
                                .timeout(Duration.ofSeconds(10)).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                detail = "status=" + r.statusCode() + " bytes=" + r.body().length();
                boolean statusOk = java.util.Arrays.stream(accepted)
                        .anyMatch(c -> c == r.statusCode());
                // 302 跳转响应体可为空，其余状态要求有正文
                if (statusOk && (r.statusCode() == 302 || !r.body().isBlank())) {
                    check(label, true, detail);
                    return;
                }
            } catch (Exception e) {
                detail = String.valueOf(e.getMessage());
            }
            Thread.sleep(3000);
        }
        check(label, false, detail);
    }

    /** 登录默认管理员（admin/admin123）后拉流程列表，验示例流程在、数据不丢 */
    static void checkLoginAndSeedFlows(String phase) {
        try {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5)).build();
            long deadline = System.currentTimeMillis() + 120_000;
            String detail = "未响应";
            while (System.currentTimeMillis() < deadline) {
                try {
                    HttpResponse<String> login = client.send(
                            HttpRequest.newBuilder(URI.create(
                                            "http://127.0.0.1:" + APP_PORT + "/auth/login"))
                                    .timeout(Duration.ofSeconds(10))
                                    .header("Content-Type", "application/json")
                                    .header("Origin", "http://127.0.0.1:" + APP_PORT)
                                    .header("Sec-Fetch-Site", "same-origin")
                                    .header("X-Forwarded-Host", "untrusted.invalid")
                                    .header("X-Forwarded-Proto", "https")
                                    .header("Forwarded", "host=untrusted.invalid;proto=https")
                                    .POST(HttpRequest.BodyPublishers.ofString(
                                            "{\"username\":\"admin\",\"password\":\"admin123\"}"))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
                    String cookie = login.headers().firstValue("set-cookie").orElse("");
                    detail = "login=" + login.statusCode();
                    if (login.statusCode() == 200 && !cookie.isBlank()) {
                        HttpResponse<String> list = client.send(
                                HttpRequest.newBuilder(URI.create(
                                                "http://127.0.0.1:" + APP_PORT
                                                        + "/crawler/list?page=1&limit=50"))
                                        .timeout(Duration.ofSeconds(10))
                                        .header("Cookie", cookie.split(";")[0])
                                        .GET().build(),
                                HttpResponse.BodyHandlers.ofString());
                        detail += " list=" + list.statusCode()
                                + " seed=" + list.body().contains("抓取每日菜价");
                        check(phase + "登录+示例流程可见（数据不丢）",
                                list.statusCode() == 200
                                        && list.body().contains("抓取每日菜价"), detail);
                        if ("冷启动".equals(phase)) checkWebSocket(client, cookie.split(";")[0]);
                        return;
                    }
                } catch (Exception e) {
                    detail = String.valueOf(e.getMessage());
                }
                Thread.sleep(3000);
            }
            check(phase + "登录+示例流程可见（数据不丢）", false, detail);
        } catch (Exception e) {
            check(phase + "登录+示例流程可见（数据不丢）", false, String.valueOf(e));
        }
    }

    /** A blank draft exercises the real authenticated WebSocket endpoint without starting a crawl. */
    static void checkWebSocket(HttpClient client, String cookie) {
        var reply = new java.util.concurrent.CompletableFuture<String>();
        java.net.http.WebSocket socket = null;
        try {
            socket = client.newWebSocketBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .header("Cookie", cookie)
                    .header("Origin", "http://127.0.0.1:" + APP_PORT)
                    .buildAsync(URI.create("ws://127.0.0.1:" + APP_PORT + "/ws"),
                            new java.net.http.WebSocket.Listener() {
                                private final StringBuilder text = new StringBuilder();
                                public void onOpen(java.net.http.WebSocket ws) { ws.request(1); }
                                public java.util.concurrent.CompletionStage<?> onText(
                                        java.net.http.WebSocket ws, CharSequence data, boolean last) {
                                    text.append(data);
                                    if (last) reply.complete(text.toString());
                                    ws.request(1);
                                    return null;
                                }
                                public void onError(java.net.http.WebSocket ws, Throwable error) {
                                    reply.completeExceptionally(error);
                                }
                            }).get(15, java.util.concurrent.TimeUnit.SECONDS);
            socket.sendText("{\"eventType\":\"test\",\"message\":\"\"}", true).join();
            String result = reply.get(15, java.util.concurrent.TimeUnit.SECONDS);
            check("WebSocket 同源升级与登录会话透传", result.contains("流程 XML 为空"), result);
        } catch (Exception error) {
            check("WebSocket 同源升级与登录会话透传", false, error.toString());
        } finally {
            if (socket != null) socket.abort();
        }
    }

    static void checkTables() {
        // 初始化脚本建 15 表，app 启动可能再自动建表，故断言 >=15
        CountResult tables = captureCount(List.of("docker", "exec", "crawler-flow-mysql",
                "mysql", "-uroot", "-p" + PASSWORD, "-N", "-e",
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE table_schema='crawlerflow'"));
        int n = tables.count();
        check("初始化脚本自动导入（表数>=15）", n >= 15,
                "tables=" + n + " rc=" + tables.exitCode() + " raw=" + tables.stdout().trim());
        CountResult flows = captureCount(List.of("docker", "exec", "crawler-flow-mysql",
                "mysql", "-uroot", "-p" + PASSWORD, "-N", "-e",
                "SELECT COUNT(*) FROM crawlerflow.sp_flow"));
        int flowCount = flows.count();
        check("种子流程已导入（sp_flow>=1）", flowCount >= 1,
                "sp_flow=" + flowCount + " rc=" + flows.exitCode() + " raw=" + flows.stdout().trim());
    }

    /** A count is valid only when the command succeeded and stdout contains one integer. */
    record CountResult(int exitCode, String stdout) {
        int count() {
            String value = stdout.strip();
            if (exitCode != 0 || !value.matches("[0-9]+")) {
                return -1;
            }
            try {
                return Integer.parseInt(value);
            } catch (NumberFormatException e) {
                return -1;
            }
        }
    }

    static CountResult captureCount(List<String> cmd) {
        try {
            // Keep MySQL CLI warnings on stderr regardless of their arrival order.
            // Inheriting stderr also avoids blocking on an unread stderr pipe.
            Process p = new ProcessBuilder(cmd)
                    .redirectError(ProcessBuilder.Redirect.INHERIT).start();
            String stdout = new String(p.getInputStream().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            return new CountResult(p.waitFor(), stdout);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new CountResult(-1, e.toString());
        } catch (java.io.IOException e) {
            return new CountResult(-1, e.toString());
        }
    }

    static void checkHealthy() throws Exception {
        long deadline = System.currentTimeMillis() + 180_000;
        String status = "";
        while (System.currentTimeMillis() < deadline) {
            status = capture(List.of("docker", "inspect", "-f",
                    "{{.State.Health.Status}}", "crawler-flow-app")).trim();
            if ("healthy".equals(status)) {
                break;
            }
            Thread.sleep(5000);
        }
        check("app 容器 health=healthy", "healthy".equals(status), "health=" + status);
        check("后端无发布端口", capture(List.of("docker", "port", "crawler-flow-app")).isBlank(), "仅内部网络访问");
        String frontendHealth = capture(List.of("docker", "inspect", "-f", "{{.State.Health.Status}}", "crawler-flow-frontend")).trim();
        check("frontend 容器健康检查已配置", List.of("healthy", "starting").contains(frontendHealth), frontendHealth);
    }

    static String capture(List<String> cmd) {
        try {
            Process p = new ProcessBuilder(new ArrayList<>(cmd))
                    .redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            p.waitFor();
            return out;
        } catch (Exception e) {
            return String.valueOf(e);
        }
    }

    static void check(String label, boolean ok, String detail) {
        if (ok) {
            passed++;
            System.out.println("[PASS] " + label + " | " + detail);
        } else {
            failed++;
            System.out.println("[FAIL] " + label + " | " + detail);
        }
    }

    static void annotateFailures() {
        java.io.PrintStream orig = System.out;
        System.setOut(new java.io.PrintStream(new java.io.OutputStream() {
            private final java.io.ByteArrayOutputStream line =
                    new java.io.ByteArrayOutputStream();
            private int errors;
            @Override public void write(int b) {
                orig.write(b);
                if (b == '\n') {
                    String l = line.toString(java.nio.charset.StandardCharsets.UTF_8).trim();
                    line.reset();
                    if ((l.contains("[FAIL]") || l.contains("SUMMARY")) && errors < 24) {
                        errors++;
                        orig.println("::error::" + l.replace("%", "%25")
                                .replace("\r", "%0D"));
                    }
                } else if (b != '\r') {
                    line.write(b);
                }
            }
        }, true, java.nio.charset.StandardCharsets.UTF_8));
    }
}
