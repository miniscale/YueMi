package me.ag2s.epublib.epub;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import me.ag2s.epublib.domain.EpubBook;
import me.ag2s.epublib.domain.LazyResource;
import me.ag2s.epublib.domain.Resource;

/** 可由独立 JVM 运行的资源回归样本，不依赖 Android 运行时或新增测试依赖。 */
public final class EpubResourceStreamingTest {
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "writer-failure".equals(args[0])) {
            writerPropagatesMissingResourceAndClosesOutput();
            System.out.println("PASS writerPropagatesMissingResourceAndClosesOutput");
            return;
        }
        lazyResourceOpensOnlyWhenWrittenAndPreservesDigest();
        resourceWriteClosesInputOnReadFailure();
        resourceWriteClosesInputOnOutputFailure();
        lazyInitializeClosesInputOnFailure();
        writerPropagatesMissingResourceAndClosesOutput();
        writerPreservesZipHrefAndDigest();
        System.out.println("PASS EpubResourceStreamingTest: 6 tests");
    }

    static void lazyResourceOpensOnlyWhenWrittenAndPreservesDigest() throws Exception {
        byte[] data = new byte[81923];
        for (int i = 0; i < data.length; i++) data[i] = (byte) (i * 31);
        AtomicInteger opens = new AtomicInteger();
        AtomicInteger closes = new AtomicInteger();
        LazyResource resource = new LazyResource(href -> {
            opens.incrementAndGet();
            return new ByteArrayInputStream(data) {
                @Override public void close() { closes.incrementAndGet(); }
            };
        }, "Fonts/body.ttf");
        check(opens.get() == 0, "resource opened eagerly");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        writeTo(resource, output);
        check(opens.get() == 1 && closes.get() == 1, "stream ownership");
        check(!resource.isInitialized(), "write retained resource bytes");
        check(Arrays.equals(sha(data), sha(output.toByteArray())), "digest mismatch");
        check(resource.getMediaType() != null, "media type lost");
    }

    static void resourceWriteClosesInputOnReadFailure() throws Exception {
        AtomicInteger closes = new AtomicInteger();
        Resource resource = new LazyResource(href -> failingStream(closes), "Images/a.jpg");
        expectFailure(() -> writeTo(resource, new ByteArrayOutputStream()), IOException.class);
        check(closes.get() == 1, "read failure leaked input");
    }

    static void resourceWriteClosesInputOnOutputFailure() throws Exception {
        AtomicInteger closes = new AtomicInteger();
        Resource resource = new LazyResource(href -> new ByteArrayInputStream(new byte[4]) {
            @Override public void close() { closes.incrementAndGet(); }
        }, "Images/a.jpg");
        expectFailure(() -> writeTo(resource, new OutputStream() {
            @Override public void write(int b) throws IOException { throw new IOException("disk full"); }
        }), IOException.class);
        check(closes.get() == 1, "output failure leaked input");
    }

    static void lazyInitializeClosesInputOnFailure() throws Exception {
        AtomicInteger closes = new AtomicInteger();
        LazyResource resource = new LazyResource(href -> failingStream(closes), "Images/a.jpg");
        expectFailure(resource::getData, IOException.class);
        check(closes.get() == 1 && !resource.isInitialized(), "initialization failure leaked input/cache");
    }

    static void writerPropagatesMissingResourceAndClosesOutput() throws Exception {
        EpubBook book = new EpubBook();
        book.getResources().add(new LazyResource(href -> { throw new IOException("source gone"); }, "gone.jpg"));
        AtomicInteger closes = new AtomicInteger();
        AtomicInteger ends = new AtomicInteger();
        OutputStream out = new ByteArrayOutputStream() {
            @Override public void close() { closes.incrementAndGet(); }
        };
        EpubWriter writer = new EpubWriter().setCallback(new EpubWriterProcessor.Callback() {
            @Override public void onProgressing(int total, int progress) { }
            @Override public void onEnd(EpubBook ignored) { ends.incrementAndGet(); }
        });
        expectFailure(() -> writer.write(book, out), IOException.class);
        check(closes.get() == 1, "ZIP output not closed after failure");
        check(ends.get() == 0, "writer reported successful end after failure");
    }

    static void writerPreservesZipHrefAndDigest() throws Exception {
        byte[] data = new byte[] {0, 12, -1, 54};
        LazyResource resource = new LazyResource(href -> new ByteArrayInputStream(data), "Images/a.png");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            Method write = EpubWriter.class.getDeclaredMethod("writeResource", Resource.class, ZipOutputStream.class);
            write.setAccessible(true);
            invoke(write, new EpubWriter(), resource, zip);
        }
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            check("OEBPS/Images/a.png".equals(zip.getNextEntry().getName()), "href changed");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int count;
            while ((count = zip.read(buffer)) != -1) bytes.write(buffer, 0, count);
            check(Arrays.equals(sha(data), sha(bytes.toByteArray())), "ZIP digest mismatch");
        }
        check("image/png".equals(resource.getMediaType().getName()), "media type changed");
    }

    private static InputStream failingStream(AtomicInteger closes) {
        return new InputStream() {
            @Override public int read() throws IOException { throw new IOException("read failed"); }
            @Override public void close() { closes.incrementAndGet(); }
        };
    }

    // 反射让样本能先在旧实现上编译，并以缺失 writeTo 作为明确红灯。
    static void writeTo(Resource resource, OutputStream output) throws Exception {
        invoke(Resource.class.getMethod("writeTo", OutputStream.class), resource, output);
    }

    private static void invoke(Method method, Object target, Object... args) throws Exception {
        try { method.invoke(target, args); }
        catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception) throw (Exception) e.getCause();
            throw e;
        }
    }

    private static byte[] sha(byte[] bytes) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(bytes);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void expectFailure(Checked action, Class<? extends Throwable> expected) throws Exception {
        try { action.run(); }
        catch (Throwable t) { if (expected.isInstance(t)) return; throw t; }
        throw new AssertionError("Expected " + expected.getSimpleName());
    }

    private interface Checked { void run() throws Exception; }
}
