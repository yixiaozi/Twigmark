package org.freeplane.features.help;

import java.awt.Color;

import javax.swing.JTextPane;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

/** Colors the characters that differ, the way a file compare tool marks a change. */
final class CompareTextHighlight {
	private static final Color REMOVED_BG = new Color(254, 205, 211);
	private static final Color REMOVED_FG = new Color(153, 27, 27);
	private static final Color ADDED_BG = new Color(187, 247, 208);
	private static final Color ADDED_FG = new Color(21, 128, 61);

	private CompareTextHighlight() {
	}

	static void show(final JTextPane pane, final String self, final String other, final boolean removedSide) {
		pane.setEditable(false);
		pane.setBackground(Color.WHITE);
		final StyledDocument document = pane.getStyledDocument();
		try {
			document.remove(0, document.getLength());
		}
		catch (Exception ignored) {
		}
		final String text = self == null ? "" : self;
		final String against = other == null ? "" : other;
		final int prefix = commonPrefix(text, against);
		final int suffix = commonSuffix(text, against, prefix);
		insert(document, text.substring(0, prefix), false, removedSide);
		final String middle = text.substring(prefix, text.length() - suffix);
		final String otherMiddle = against.substring(prefix, against.length() - suffix);
		if (middle.length() > 0) {
			if ((long) middle.length() * (long) otherMiddle.length() <= 250000L) {
				insertChanged(document, middle, changedChars(middle, otherMiddle), removedSide);
			}
			else {
				insert(document, middle, true, removedSide);
			}
		}
		insert(document, text.substring(text.length() - suffix), false, removedSide);
		pane.setCaretPosition(0);
	}

	private static void insertChanged(final StyledDocument document, final String text, final boolean[] changed,
	        final boolean removedSide) {
		int start = 0;
		while (start < text.length()) {
			final boolean mark = changed[start];
			int end = start + 1;
			while (end < text.length() && changed[end] == mark) {
				end++;
			}
			insert(document, text.substring(start, end), mark, removedSide);
			start = end;
		}
	}

	private static void insert(final StyledDocument document, final String text, final boolean mark,
	        final boolean removedSide) {
		if (text.length() == 0) {
			return;
		}
		final SimpleAttributeSet style = new SimpleAttributeSet();
		StyleConstants.setFontFamily(style, "Dialog");
		StyleConstants.setFontSize(style, 13);
		if (mark) {
			StyleConstants.setBackground(style, removedSide ? REMOVED_BG : ADDED_BG);
			StyleConstants.setForeground(style, removedSide ? REMOVED_FG : ADDED_FG);
		}
		try {
			document.insertString(document.getLength(), text, style);
		}
		catch (Exception ignored) {
		}
	}

	private static int commonPrefix(final String left, final String right) {
		final int limit = Math.min(left.length(), right.length());
		int index = 0;
		while (index < limit && left.charAt(index) == right.charAt(index)) {
			index++;
		}
		return index;
	}

	private static int commonSuffix(final String left, final String right, final int prefix) {
		int suffix = 0;
		while (suffix < left.length() - prefix && suffix < right.length() - prefix
		        && left.charAt(left.length() - 1 - suffix) == right.charAt(right.length() - 1 - suffix)) {
			suffix++;
		}
		return suffix;
	}

	private static boolean[] changedChars(final String self, final String other) {
		final int rows = self.length();
		final int cols = other.length();
		final int[][] scores = new int[rows + 1][cols + 1];
		for (int i = 1; i <= rows; i++) {
			for (int j = 1; j <= cols; j++) {
				if (self.charAt(i - 1) == other.charAt(j - 1)) {
					scores[i][j] = scores[i - 1][j - 1] + 1;
				}
				else {
					scores[i][j] = Math.max(scores[i - 1][j], scores[i][j - 1]);
				}
			}
		}
		final boolean[] changed = new boolean[rows];
		for (int i = 0; i < rows; i++) {
			changed[i] = true;
		}
		int i = rows;
		int j = cols;
		while (i > 0 && j > 0) {
			if (self.charAt(i - 1) == other.charAt(j - 1)) {
				changed[i - 1] = false;
				i--;
				j--;
			}
			else if (scores[i - 1][j] >= scores[i][j - 1]) {
				i--;
			}
			else {
				j--;
			}
		}
		return changed;
	}
}
