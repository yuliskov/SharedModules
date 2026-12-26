package com.liskovsoft.sharedutils.okhttp;

import org.junit.Assume;
import org.junit.rules.ExternalResource;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * A SOCKS5 proxy with username/password auth, in a container, for a test (e.g. OkHttpManagerTest): started before the test on a free
 * port of 127.0.0.1, with a user and password of its own, and removed after it. Its image is built from socks5proxy/Containerfile (next
 * to this class in the test resources) the first time, and again whenever that file changes: its tag is the file's hash.<br/>
 * Podman first, then Docker. With neither usable (not installed, no access to Docker's socket) the test is skipped, not failed.<br/>
 * A container outlives its test only if the JVM is killed outright: a shutdown hook removes it otherwise, and the proxy exits on its own
 * after PROXY_MAX_LIFE_S (see the Containerfile), started with --rm.
 */
public final class Socks5ProxyContainer extends ExternalResource {
    private static final String CONTAINERFILE = "socks5proxy/Containerfile";
    private static final String IMAGE = "localhost/sharedutils-socks5-test";
    private static final String HOST = "127.0.0.1";
    private static final String PROXY_PORT = "1080/tcp";
    private static final long BUILD_TIMEOUT_S = 600;
    private static final long COMMAND_TIMEOUT_S = 60;
    /**
     * Tries at the proxy's handshake once it runs (see #waitUntilReady), READY_PAUSE_MS apart: about 15 s. Counted, not timed: the
     * test's clock may be Robolectric's.
     */
    private static final int READY_TRIES = 75;
    private static final long READY_PAUSE_MS = 200;
    private final String mUser;
    private final String mPassword;
    private List<String> mRuntime;
    private String mName;
    private Thread mRemoveOnExit;
    private int mPort = -1;

    public Socks5ProxyContainer() {
        SecureRandom random = new SecureRandom();
        mUser = "u" + toHex(randomBytes(random, 4));
        mPassword = toHex(randomBytes(random, 16));
    }

    public String getHost() {
        return HOST;
    }

    /**
     * The port of 127.0.0.1 the proxy listens on, while the test runs
     */
    public int getPort() {
        return mPort;
    }

    public String getUser() {
        return mUser;
    }

    public String getPassword() {
        return mPassword;
    }

    @Override
    protected void before() throws Throwable {
        mRuntime = findRuntime();
        Assume.assumeTrue("Neither podman nor docker can run a container here: the SOCKS5 proxy test is skipped", mRuntime != null);

        String image = buildImageIfMissing();
        mName = "sharedutils-socks5-" + toHex(randomBytes(new SecureRandom(), 4));
        mRemoveOnExit = new Thread(this::remove, "socks5-proxy-remove");
        Runtime.getRuntime().addShutdownHook(mRemoveOnExit);

        try {
            run(COMMAND_TIMEOUT_S, "run", "-d", "--rm", "--name", mName, "-p", HOST + "::1080",
                    "-e", "PROXY_USER=" + mUser, "-e", "PROXY_PASSWORD=" + mPassword, image);
            mPort = parsePort(run(COMMAND_TIMEOUT_S, "port", mName, PROXY_PORT));
            waitUntilReady();
        } catch (Throwable e) {
            // JUnit doesn't call after() when before() fails
            after();
            throw e;
        }
    }

    @Override
    protected void after() {
        remove();

        if (mRemoveOnExit != null) {
            try {
                Runtime.getRuntime().removeShutdownHook(mRemoveOnExit);
            } catch (IllegalStateException e) {
                // The JVM is exiting already: the hook removes nothing, it ran remove() before
            }
            mRemoveOnExit = null;
        }
    }

    /**
     * The first runtime that answers "info": podman as configured, podman with the rootless default storage (a system storage.conf may
     * name root's paths for every user, and podman can't write those as one), then docker. Null for none.
     */
    private static List<String> findRuntime() {
        List<List<String>> candidates = new ArrayList<>();
        candidates.add(Arrays.asList("podman"));

        String runtimeDir = System.getenv("XDG_RUNTIME_DIR");
        String home = System.getProperty("user.home");

        if (runtimeDir != null && home != null) {
            candidates.add(Arrays.asList("podman", "--root", home + "/.local/share/containers/storage",
                    "--runroot", runtimeDir + "/containers"));
        }

        candidates.add(Arrays.asList("docker"));

        for (List<String> candidate : candidates) {
            if (exitCode(candidate, COMMAND_TIMEOUT_S, "info") == 0) {
                return candidate;
            }
        }

        return null;
    }

    /**
     * The image of the Containerfile as it is now: built when no image has its hash as the tag
     */
    private String buildImageIfMissing() throws IOException, InterruptedException {
        byte[] containerfile = readContainerfile();
        String image = IMAGE + ":" + sha256(containerfile).substring(0, 12);

        if (exitCode(mRuntime, COMMAND_TIMEOUT_S, "image", "inspect", image) == 0) {
            return image;
        }

        File dir = Files.createTempDirectory("socks5proxy").toFile();
        File file = new File(dir, "Containerfile");

        try {
            Files.write(file.toPath(), containerfile);
            run(BUILD_TIMEOUT_S, "build", "-t", image, "-f", file.getAbsolutePath(), dir.getAbsolutePath());
        } finally {
            file.delete();
            dir.delete();
        }

        return image;
    }

    private static byte[] readContainerfile() throws IOException {
        try (InputStream in = Socks5ProxyContainer.class.getResourceAsStream(CONTAINERFILE)) {
            if (in == null) {
                throw new IOException("Not on the test classpath: " + CONTAINERFILE);
            }

            return in.readAllBytes();
        }
    }

    /**
     * Till the proxy answers a SOCKS5 greeting that offers username/password auth with that method: the published port may take
     * connections before the proxy listens behind it
     */
    private void waitUntilReady() throws InterruptedException {
        for (int i = 0; i < READY_TRIES; i++) {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(HOST, mPort), 1_000);
                socket.setSoTimeout(1_000);
                OutputStream out = socket.getOutputStream();
                // Version 5, 1 method: 2, username/password
                out.write(new byte[] {5, 1, 2});
                out.flush();
                InputStream in = socket.getInputStream();

                if (in.read() == 5 && in.read() == 2) {
                    return;
                }
            } catch (IOException e) {
                // Not listening yet
            }

            Thread.sleep(READY_PAUSE_MS);
        }

        throw new IllegalStateException("The SOCKS5 proxy didn't answer on " + HOST + ":" + mPort + ". Its log:\n"
                + output(mRuntime, COMMAND_TIMEOUT_S, "logs", mName));
    }

    /**
     * Once: from after(), or from the shutdown hook when the test never got there
     */
    private synchronized void remove() {
        if (mName == null || mRuntime == null) {
            return;
        }

        exitCode(mRuntime, COMMAND_TIMEOUT_S, "rm", "-f", mName);
        mName = null;
    }

    /**
     * E.g. "127.0.0.1:46793"; docker may add a line for another address
     */
    private static int parsePort(String output) {
        String first = output.trim().split("\\R")[0];

        return Integer.parseInt(first.substring(first.lastIndexOf(':') + 1).trim());
    }

    /**
     * Its output, or an IllegalStateException with it when it fails
     */
    private String run(long timeoutS, String... args) {
        Result result = execute(mRuntime, timeoutS, args);

        if (result.exitCode != 0) {
            throw new IllegalStateException(String.join(" ", command(mRuntime, args)) + " failed (" + result.exitCode + "):\n"
                    + result.output);
        }

        return result.output;
    }

    private static int exitCode(List<String> runtime, long timeoutS, String... args) {
        return execute(runtime, timeoutS, args).exitCode;
    }

    private static String output(List<String> runtime, long timeoutS, String... args) {
        return execute(runtime, timeoutS, args).output;
    }

    /**
     * Exit code -1 when it couldn't start (not installed) or didn't end in time (killed)
     */
    private static Result execute(List<String> runtime, long timeoutS, String... args) {
        File log = null;

        try {
            log = File.createTempFile("socks5proxy", ".log");
            Process process = new ProcessBuilder(command(runtime, args))
                    .redirectErrorStream(true)
                    .redirectOutput(log)
                    .start();

            if (!process.waitFor(timeoutS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new Result(-1, "Timed out after " + timeoutS + " s");
            }

            return new Result(process.exitValue(), new String(Files.readAllBytes(log.toPath()), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new Result(-1, e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(-1, e.toString());
        } finally {
            if (log != null) {
                log.delete();
            }
        }
    }

    private static List<String> command(List<String> runtime, String... args) {
        List<String> command = new ArrayList<>(runtime);
        command.addAll(Arrays.asList(args));
        return command;
    }

    private static byte[] randomBytes(SecureRandom random, int count) {
        byte[] bytes = new byte[count];
        random.nextBytes(bytes);
        return bytes;
    }

    private static String sha256(byte[] data) {
        try {
            return toHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder result = new StringBuilder();

        for (byte b : bytes) {
            result.append(String.format("%02x", b));
        }

        return result.toString();
    }

    private static final class Result {
        final int exitCode;
        final String output;

        Result(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output;
        }
    }
}
