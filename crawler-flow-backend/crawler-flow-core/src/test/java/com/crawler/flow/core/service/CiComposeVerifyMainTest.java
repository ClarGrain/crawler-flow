package com.crawler.flow.core.service;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CiComposeVerifyMainTest {

    // Use the actual subprocess capture entry point without requiring Docker/MySQL.
    // A Java fixture keeps this regression portable to Windows, macOS and Linux.
    private CiComposeVerifyMain.CountResult run(String stdout, String stderr, boolean stderrFirst,
                                                int exitCode) throws Exception {
        return CiComposeVerifyMain.captureCount(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", Path.of(CliFixture.class.getProtectionDomain().getCodeSource()
                        .getLocation().toURI()).toString(), CliFixture.class.getName(),
                stdout, stderr, Boolean.toString(stderrFirst), Integer.toString(exitCode)));
    }

    public static class CliFixture {
        public static void main(String[] args) {
            if (Boolean.parseBoolean(args[2])) System.err.print(args[1]);
            System.out.print(args[0]);
            if (!Boolean.parseBoolean(args[2])) System.err.print(args[1]);
            System.exit(Integer.parseInt(args[3]));
        }
    }

    private static final String WARNING =
            "mysql: [Warning] Using a password on the command line interface can be insecure.\n";

    @Test
    void stderrWarningBeforeSqlResult() throws Exception {
        var result = run("44\n", WARNING, true, 0);
        assertEquals(0, result.exitCode());
        assertEquals("44\n", result.stdout());
        assertEquals(44, result.count());
    }

    @Test
    void stderrWarningAfterSqlResult() throws Exception {
        var result = run("2\n", WARNING, false, 0);
        assertEquals(0, result.exitCode());
        assertEquals("2\n", result.stdout());
        assertEquals(2, result.count());
    }

    @Test
    void nonzeroExitInvalidatesEvenNumericStdout() throws Exception {
        var result = run("44\n", "ERROR\n", false, 7);
        assertEquals(7, result.exitCode());
        assertEquals("44\n", result.stdout());
        assertEquals(-1, result.count());
    }

    @Test
    void nonnumericOrAmbiguousStdoutFails() throws Exception {
        for (String stdout : List.of("", "not a count", "ERROR\n44", "44\n2", "2\nERROR",
                "+44", "-1", "2147483648")) {
            assertEquals(-1, new CiComposeVerifyMain.CountResult(0, stdout).count(), stdout);
        }
        assertEquals(0, new CiComposeVerifyMain.CountResult(0, "0\n").count());
        assertEquals(-1, run("", "44\n", false, 0).count());
    }
}
