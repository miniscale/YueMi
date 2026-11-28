package io.legado.app.data.entities;
import java.util.concurrent.ConcurrentHashMap;
public class Book {
    public String name = "book";
    private final ConcurrentHashMap<String,String> variableMap = new ConcurrentHashMap<>();
    public int configReads;
    public ConcurrentHashMap<String,String> getVariableMap() { return variableMap; }
    public ReadConfig getConfig() { configReads++; return new ReadConfig(); }
    public java.nio.charset.Charset fileCharset() { return java.nio.charset.StandardCharsets.UTF_8; }
    public java.util.List<String> getList() { return new java.util.ArrayList<>(java.util.Arrays.asList("a", "b")); }
    public String[] getArray() { return new String[] {"a", "b"}; }
    public void upCustomIntro() { name = "changed"; }
    public void addDelTag(int tag) { name = "tag"; }
    public void migrateTo(Book other) { other.name = name; }
    public void delete() { name = "deleted"; }
    public static class ReadConfig { public boolean reverseToc; }
}
