package com.wesley.web_scraper.scraper.fetch;

import java.util.Set;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Comment;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeTraversor;
import org.jsoup.select.NodeVisitor;

/** Pure HTML-to-text cleanup (no I/O). Removes noise, keeps readable structure, truncates. */
public final class HtmlCleaner {

	public record Cleaned(String title, String text, boolean truncated) {
	}

	private static final String REMOVE = "script, style, noscript, nav, footer, iframe, svg, template, "
			+ "[hidden], [aria-hidden=true]";

	private static final Pattern HIDDEN_STYLE = Pattern
			.compile("(?i)(^|;)\\s*(display\\s*:\\s*none|visibility\\s*:\\s*hidden)\\s*(!important\\s*)?(;|$)");

	private static final Set<String> BLOCKS = Set.of("p", "div", "section", "article", "aside", "main", "header",
			"h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "li", "table", "tr", "form", "fieldset", "blockquote",
			"pre", "dl", "dt", "dd", "figure", "figcaption", "address", "details", "summary", "hr", "body");

	private HtmlCleaner() {
	}

	public static Cleaned clean(String html, int maxChars) {
		Document doc = Jsoup.parse(html == null ? "" : html);
		String title = doc.title().strip();
		doc.select(REMOVE).remove();
		for (Element e : doc.select("[style]")) {
			if (HIDDEN_STYLE.matcher(e.attr("style")).find()) {
				e.remove();
			}
		}
		doc.filter(new org.jsoup.select.NodeFilter() {
			@Override
			public FilterResult head(Node node, int depth) {
				return node instanceof Comment ? FilterResult.REMOVE : FilterResult.CONTINUE;
			}

			@Override
			public FilterResult tail(Node node, int depth) {
				return FilterResult.CONTINUE;
			}
		});
		Element body = doc.body();
		String text = body == null ? "" : normalize(extract(body));
		boolean truncated = text.length() > maxChars;
		if (truncated) {
			int end = maxChars;
			if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
				end--;
			}
			text = text.substring(0, end).stripTrailing();
		}
		return new Cleaned(title, text, truncated);
	}

	private static String extract(Element root) {
		StringBuilder sb = new StringBuilder();
		NodeTraversor.traverse(new NodeVisitor() {
			@Override
			public void head(Node node, int depth) {
				if (node instanceof TextNode t) {
					// source newlines are just whitespace in HTML; real breaks come from block tags and <br>
					sb.append(t.getWholeText().replace('\u00a0', ' ').replaceAll("[\\r\\n]+", " "));
				}
				else if (node instanceof Element e) {
					String tag = e.normalName();
					if (tag.equals("br")) {
						sb.append('\n');
					}
					else if (tag.equals("li")) {
						sb.append("\n- ");
					}
					else if (tag.equals("td") || tag.equals("th")) {
						sb.append(" | ");
					}
					else if (BLOCKS.contains(tag)) {
						sb.append('\n');
					}
				}
			}

			@Override
			public void tail(Node node, int depth) {
				if (node instanceof Element e && BLOCKS.contains(e.normalName()) && !e.normalName().equals("li")) {
					sb.append('\n');
				}
			}
		}, root);
		return sb.toString();
	}

	/** Collapses runs of spaces, trims lines, and keeps at most one blank line in a row. */
	private static String normalize(String raw) {
		StringBuilder out = new StringBuilder(raw.length());
		boolean lastBlank = true;
		for (String line : raw.split("\n", -1)) {
			String l = line.replaceAll("[\\s\\p{Z}]+", " ").strip();
			// a row with only cell separators or an empty bullet has no content
			if (l.matches("[|\\s-]*")) {
				l = "";
			}
			if (l.isEmpty()) {
				if (!lastBlank) {
					out.append('\n');
				}
				lastBlank = true;
			}
			else {
				out.append(l).append('\n');
				lastBlank = false;
			}
		}
		return out.toString().strip();
	}

}
