package com.wallace.whocool.service;

import com.wallace.whocool.vo.StoreKnowledge.Citation;
import com.wallace.whocool.vo.StoreKnowledge.Document;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 仅在已授权且未过期的文档中检索。规范化只用于匹配，引用保留原文和行号。 */
final class KnowledgeSearch {
    private static final int LIMIT = 5;
    private static final int WINDOW = 360;
    private static final int OVERLAP = 80;
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern FILLER = Pattern.compile("请问|怎么|如何|什么|多少|应该|可以|需要|吗$");
    private record Hit(Citation citation, int score) { }

    private KnowledgeSearch() { }

    static String normalize(String value) {
        String text = Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return SEPARATORS.matcher(text).replaceAll("");
    }

    static List<Citation> search(List<Document> documents, String question) {
        String query = FILLER.matcher(normalize(question)).replaceAll("");
        if (query.length() < 2) return List.of();
        var terms = new HashSet<String>();
        for (int i = 1; i < query.length(); i++) terms.add(query.substring(i - 1, i + 1));
        var hits = new ArrayList<Hit>();
        for (var doc : documents) {
            String[] lines = doc.content().split("\\R");
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].strip();
                // 重叠窗口避免长行边界截断关键词，每行只保留一处最相关的原文。
                int best = 0;
                String excerpt = "";
                for (int start = 0; start < line.length(); start += WINDOW - OVERLAP) {
                    int end = Math.min(start + WINDOW, line.length());
                    if (Character.isLowSurrogate(line.charAt(start))) start++;
                    if (end < line.length() && Character.isLowSurrogate(line.charAt(end))) end--;
                    String part = line.substring(start, end);
                    String text = normalize(part);
                    int score = 0;
                    if (text.contains(query)) score = terms.size() + 1;
                    else if (text.length() >= 2) {
                        for (var term : terms) if (text.contains(term)) score++;
                    }
                    if (score > best) {
                        best = score;
                        excerpt = part;
                    }
                    if (end == line.length()) break;
                }
                // 至少命中三分之一的相邻双字组合，避免长问题仅凭一个常用词召回。
                if (best * 3 < terms.size()) continue;
                var citation = new Citation(doc.id(), doc.title(), doc.source(), doc.version(), doc.expiresOn(), i + 1, excerpt);
                hits.add(new Hit(citation, best));
                hits.sort(Comparator.comparingInt(Hit::score).reversed());
                if (hits.size() > LIMIT) hits.removeLast();
            }
        }
        return hits.stream().map(Hit::citation).toList();
    }
}
