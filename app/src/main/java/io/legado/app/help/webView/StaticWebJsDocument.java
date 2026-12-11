package io.legado.app.help.webView;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.util.ArrayList;
import java.util.Locale;

/**
 * 将不受信 HTML 转为受信 WebJs 规则的静态 DOM 输入。
 *
 * <p>净化保留常用选择器、文本、相对链接和脚本数据文本；CSP 是浏览器解析差异及
 * 规则后续插入内容的第二层防线。宿主还必须封锁资源与导航，且不得复用到主动网页。
 * 此类不是可用于普通浏览器页面的通用 HTML 清洗器。
 */
public final class StaticWebJsDocument {
    private static final String POLICY = "default-src 'none'; script-src 'none'; "
            + "style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-src 'none'";

    private StaticWebJsDocument() {}

    /** 返回自带首个 CSP 的完整文档；调用方只能将受信规则通过原生执行入口注入。 */
    public static String prepare(String html) {
        Document document = Jsoup.parse(html);
        document.outputSettings().prettyPrint(false);
        // 删除会创建执行上下文、改变解析模式或替换文档的节点，而非依赖随机桥名。
        document.select("iframe,frame,frameset,object,embed,applet,base,meta,link,svg,math,noscript").remove();
        for (Element element : document.getAllElements()) {
            for (Attribute attribute : new ArrayList<>(element.attributes().asList())) {
                String name = attribute.getKey().toLowerCase(Locale.ROOT);
                String value = attribute.getValue().replaceAll("[\\x00-\\x20]", "")
                        .toLowerCase(Locale.ROOT);
                if (name.startsWith("on") || name.equals("srcdoc")
                        || ((name.equals("href") || name.equals("src") || name.equals("xlink:href")
                        || name.equals("action") || name.equals("formaction"))
                        && (value.startsWith("javascript:") || value.startsWith("vbscript:")
                        || value.startsWith("data:")))) {
                    element.removeAttr(attribute.getKey());
                }
            }
            if (element.normalName().equals("script")) {
                // 书源常从 script 取 JSON/变量文本，保留数据但不允许浏览器执行。
                element.removeAttr("src");
                String type = element.attr("type").trim().toLowerCase(Locale.ROOT);
                if (!type.equals("application/json") && !type.equals("application/ld+json")) {
                    element.attr("type", "application/x-legado-inert");
                }
            }
        }
        document.head().prependElement("meta")
                .attr("http-equiv", "Content-Security-Policy").attr("content", POLICY);
        return document.outerHtml();
    }
}
