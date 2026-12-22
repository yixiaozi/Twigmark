package org.freeplane.features.help;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.StringReader;
import java.nio.charset.Charset;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.xml.sax.InputSource;

/**
 * Reads a mind map. Some saved maps write an emoji as two UTF-16 halves,
 * such as &amp;#xd83d;&amp;#xdce1;. Java's XML reader rejects those halves,
 * so they are joined into one character before parsing.
 */
final class MindMapXml {
	private static final Charset UTF8 = Charset.forName("UTF-8");
	private static final Pattern HEX_PAIR = Pattern.compile(
	        "&#x([dD][89aAbB][0-9a-fA-F]{2});\\s*&#x([dD][c-fC-F][0-9a-fA-F]{2});");
	private static final Pattern DEC_PAIR = Pattern.compile("&#(5[5-6][0-9]{3});\\s*&#(5[6-7][0-9]{3});");

	private MindMapXml() {
	}

	static Document parse(final File file) throws Exception {
		final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		try {
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		}
		catch (Exception ignored) {
		}
		final DocumentBuilder builder = factory.newDocumentBuilder();
		final String text = joinSurrogates(read(file));
		return builder.parse(new InputSource(new StringReader(text)));
	}

	private static String joinSurrogates(final String text) {
		return replacePairs(replacePairs(text, HEX_PAIR, 16), DEC_PAIR, 10);
	}

	private static String replacePairs(final String text, final Pattern pattern, final int radix) {
		final Matcher matcher = pattern.matcher(text);
		final StringBuffer out = new StringBuffer();
		while (matcher.find()) {
			final int high = Integer.parseInt(matcher.group(1), radix);
			final int low = Integer.parseInt(matcher.group(2), radix);
			if (high < 0xD800 || high > 0xDBFF || low < 0xDC00 || low > 0xDFFF) {
				matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group()));
				continue;
			}
			final int code = 0x10000 + ((high - 0xD800) << 10) + (low - 0xDC00);
			matcher.appendReplacement(out, "&#x" + Integer.toHexString(code) + ";");
		}
		matcher.appendTail(out);
		return out.toString();
	}

	private static String read(final File file) throws Exception {
		final FileInputStream in = new FileInputStream(file);
		try {
			final ByteArrayOutputStream out = new ByteArrayOutputStream();
			final byte[] buf = new byte[8192];
			int n;
			while ((n = in.read(buf)) >= 0) {
				out.write(buf, 0, n);
			}
			return new String(out.toByteArray(), UTF8);
		}
		finally {
			in.close();
		}
	}
}
