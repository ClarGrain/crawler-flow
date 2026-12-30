package com.crawler.flow.core.service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * CI 真 MySQL 验证入口（仅 GitHub Actions 的 build job 经 exec 插件 profile 触发，
 * 本地 mvn package 不跑）：用 runner 自带 Docker 起临时 mysql:8.4 容器，
 * 跑 DbIntegrationVerifyTest 四场景（1 杀进程续爬 / 2 并发 fencing /
 * 3 增量水位 / 4 游标翻页 / 5 emoji·时区）+ 环境检查
 * （utf8mb4 / +08:00 时区 / db/crawlerflow.sql 冷导入完整 schema）。
 * 背景：GitHub integration 无 workflows 权限，.github/workflows/ci.yml 的
 * mysql-verify 服务容器参数无法经连接器修正，故在现有 build job 内等价验证；
 * workflow 修正后可移除本入口与 pom profile。任一断言失败退出码=1。
 */
public class CiMysqlVerifyMain {

    static final String CONTAINER = "gf-mysql-verify";
    static final String PASSWORD = "root_verify";
    static final int PORT = 13306;
    // 与 db/crawlerflow.sql 当前完整冷导入 schema 保持一致。
    static final int EXPECTED_SCHEMA_TABLES = 45;
    static int envPassed;
    static int envFailed;

    public static void main(String[] args) throws Exception {
        // 失败断言同步发 GitHub 注解（日志需管理员权限，注解公开可读，便于逐条对断言）
        java.io.PrintStream orig = System.out;
        System.setOut(new java.io.PrintStream(new java.io.OutputStream() {
            private final StringBuilder line = new StringBuilder();
            private int errors;
            @Override public void write(int b) {
                orig.write(b);
                if (b == '\n') {
                    String l = line.toString().trim();
                    line.setLength(0);
                    if ((l.contains("[FAIL]") || l.contains("SUMMARY")) && errors < 9) {
                        errors++;
                        orig.println("::error::" + l.replace("%", "%25")
                                .replace("\r", "%0D"));
                    }
                } else if (b != '\r') {
                    line.append((char) b);
                }
            }
        }, true, java.nio.charset.StandardCharsets.UTF_8));
        int failed = 0;
        try {
            startMysql();
            waitReady();
            System.setProperty("dbverify.mysql.base", "jdbc:mysql://127.0.0.1:" + PORT);
            System.setProperty("dbverify.mysql.user", "root");
            System.setProperty("dbverify.mysql.password", PASSWORD);
            failed += DbIntegrationVerifyTest.runAll();
            failed += envChecks();
        } catch (Throwable t) {
            failed++;
            System.out.println("[FAIL] CiMysqlVerifyMain 异常 | " + t);
            t.printStackTrace(System.out);
            dumpLogs();
        } finally {
            runQuiet(List.of("docker", "rm", "-f", CONTAINER));
        }
        System.out.println("==== CiMysqlVerifyMain SUMMARY failed=" + failed
                + " envPassed=" + envPassed + " envFailed=" + envFailed);
        System.exit(failed == 0 ? 0 : 1);
    }

    static void startMysql() throws Exception {
        runQuiet(List.of("docker", "rm", "-f", CONTAINER));
        // mysqld 参数放在镜像名之后（docker run 的 command 位置），
        // 不能放进服务容器 options（那是 docker create 选项，会 unknown flag）
        int rc = runInherit(List.of("docker", "run", "-d", "--name", CONTAINER,
                "-e", "MYSQL_ROOT_PASSWORD=" + PASSWORD,
                "-p", PORT + ":3306",
                "mysql:8.4",
                "--character-set-server=utf8mb4",
                "--collation-server=utf8mb4_0900_ai_ci",
                "--default-time-zone=+08:00"));
        if (rc != 0) {
            throw new IllegalStateException("docker run mysql:8.4 失败 rc=" + rc);
        }
    }

    static void waitReady() throws Exception {
        long deadline = System.currentTimeMillis() + 180_000;
        while (System.currentTimeMillis() < deadline) {
            int rc = runQuiet(List.of("docker", "exec", CONTAINER,
                    "mysqladmin", "ping", "-h", "localhost", "-p" + PASSWORD));
            if (rc == 0) {
                try (Connection c = connect(""); Statement st = c.createStatement();
                     ResultSet rs = st.executeQuery("SELECT 1")) {
                    if (rs.next()) {
                        System.out.println("[PASS] MySQL 容器就绪 | port=" + PORT);
                        return;
                    }
                } catch (Exception ignored) {
                    // JDBC 尚未可连，继续等
                }
            }
            Thread.sleep(2000);
        }
        dumpLogs();
        throw new IllegalStateException("MySQL 容器 180s 内未就绪");
    }

    static Connection connect(String db) throws Exception {
        return DriverManager.getConnection(
                "jdbc:mysql://127.0.0.1:" + PORT + "/" + db
                        + "?useSSL=false&allowPublicKeyRetrieval=true"
                        + "&serverTimezone=Asia/Shanghai&characterEncoding=UTF-8",
                "root", PASSWORD);
    }

    static int envChecks() throws Exception {
        try (Connection c = connect(""); Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                    "SELECT version(), @@character_set_server, @@time_zone")) {
                rs.next();
                check("环境 MySQL 版本 8.4", rs.getString(1).startsWith("8.4"), rs.getString(1));
                check("环境 character_set_server=utf8mb4",
                        "utf8mb4".equals(rs.getString(2)), rs.getString(2));
                check("环境 time_zone=+08:00", "+08:00".equals(rs.getString(3)), rs.getString(3));
            }
            st.execute("DROP DATABASE IF EXISTS crawlerflow");
            st.execute("CREATE DATABASE crawlerflow CHARACTER SET utf8mb4"
                    + " COLLATE utf8mb4_0900_ai_ci");
        }
        // 冷导入：容器内 mysql 客户端喂 db/crawlerflow.sql（与 workflow 环境步等价）
        Path sql = locateSql();
        check("环境 定位 db/crawlerflow.sql", sql != null, String.valueOf(sql));
        if (sql != null) {
            Process p = new ProcessBuilder("docker", "exec", "-i", CONTAINER,
                    "mysql", "-uroot", "-p" + PASSWORD, "--default-character-set=utf8mb4",
                    "crawlerflow")
                    .redirectInput(sql.toFile())
                    .redirectErrorStream(true)
                    .start();
            String out = new String(p.getInputStream().readAllBytes());
            int rc = p.waitFor();
            check("环境 crawlerflow.sql 冷导入", rc == 0, "rc=" + rc + " " + out.trim());
        }
        try (Connection c = connect("crawlerflow"); Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                    "SELECT COUNT(*), SUM(table_collation='utf8mb4_0900_ai_ci')"
                            + " FROM information_schema.tables WHERE table_schema='crawlerflow'")) {
                rs.next();
                check("环境 冷导入 " + EXPECTED_SCHEMA_TABLES + " 表",
                        rs.getInt(1) == EXPECTED_SCHEMA_TABLES, "tables=" + rs.getInt(1));
                check("环境 " + EXPECTED_SCHEMA_TABLES + " 表全 utf8mb4_0900_ai_ci",
                        rs.getInt(2) == EXPECTED_SCHEMA_TABLES,
                        "utf8mb4Tables=" + rs.getInt(2));
            }
            st.execute("CREATE TABLE t_emoji(v VARCHAR(50)) CHARACTER SET utf8mb4");
            st.execute("INSERT INTO t_emoji VALUES('😀𐀀é')");
            try (ResultSet rs = st.executeQuery(
                    "SELECT HEX(v), CHAR_LENGTH(v) FROM t_emoji")) {
                rs.next();
                check("环境 四字节 emoji 往返", "F09F9880F0908080C3A9".equals(rs.getString(1))
                        && rs.getInt(2) == 3, rs.getString(1) + " len=" + rs.getInt(2));
            }
        }
        return envFailed;
    }

    static Path locateSql() {
        for (String rel : List.of("db/crawlerflow.sql", "../db/crawlerflow.sql",
                "../../db/crawlerflow.sql", "../../../db/crawlerflow.sql")) {
            Path p = Path.of(rel).toAbsolutePath().normalize();
            if (Files.exists(p)) {
                return p;
            }
        }
        return null;
    }

    static void check(String label, boolean ok, String detail) {
        if (ok) {
            envPassed++;
            System.out.println("[PASS] " + label + " | " + detail);
        } else {
            envFailed++;
            System.out.println("[FAIL] " + label + " | " + detail);
        }
    }

    static void dumpLogs() {
        try {
            System.out.println("---- docker logs " + CONTAINER + " (tail) ----");
            Process p = new ProcessBuilder("docker", "logs", "--tail", "80", CONTAINER)
                    .redirectErrorStream(true).start();
            System.out.println(new String(p.getInputStream().readAllBytes()));
            p.waitFor();
        } catch (Exception ignored) {
            // 日志仅供定位，失败不掩盖原错误
        }
    }

    static int runInherit(List<String> cmd) throws Exception {
        return new ProcessBuilder(new ArrayList<>(cmd)).inheritIO().start().waitFor();
    }

    static int runQuiet(List<String> cmd) {
        try {
            Process p = new ProcessBuilder(new ArrayList<>(cmd))
                    .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor();
        } catch (Exception e) {
            return -1;
        }
    }
}
