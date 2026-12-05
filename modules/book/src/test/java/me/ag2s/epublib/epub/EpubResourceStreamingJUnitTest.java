package me.ag2s.epublib.epub;

import org.junit.Test;

/** 将独立 JVM 样本接入模块标准测试任务，保留原探针入口。 */
public class EpubResourceStreamingJUnitTest {
    @Test
    public void lazyResourceOpensOnlyWhenWrittenAndPreservesDigest() throws Exception {
        EpubResourceStreamingTest.lazyResourceOpensOnlyWhenWrittenAndPreservesDigest();
    }

    @Test
    public void resourceWriteClosesInputOnReadFailure() throws Exception {
        EpubResourceStreamingTest.resourceWriteClosesInputOnReadFailure();
    }

    @Test
    public void resourceWriteClosesInputOnOutputFailure() throws Exception {
        EpubResourceStreamingTest.resourceWriteClosesInputOnOutputFailure();
    }

    @Test
    public void lazyInitializeClosesInputOnFailure() throws Exception {
        EpubResourceStreamingTest.lazyInitializeClosesInputOnFailure();
    }

    @Test
    public void writerPropagatesMissingResourceAndClosesOutput() throws Exception {
        EpubResourceStreamingTest.writerPropagatesMissingResourceAndClosesOutput();
    }

    @Test
    public void writerPreservesZipHrefAndDigest() throws Exception {
        EpubResourceStreamingTest.writerPreservesZipHrefAndDigest();
    }
}
