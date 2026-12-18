package org.docear.plugin.core.ui;

import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.AWTEventListener;
import java.awt.event.ActionListener;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

import javax.swing.AbstractButton;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;

import org.freeplane.core.ui.AFreeplaneAction;
import org.freeplane.core.ui.ribbon.RibbonActionContributorFactory.RibbonActionListener;
import org.freeplane.core.util.TextUtils;

/**
 * Closes an undecorated palette when the user clicks outside it.
 * A click on the button that opened it is left for that button to toggle.
 */
public final class FloatingPanelDismiss {
	private FloatingPanelDismiss() {
	}

	public static void install(final Window window, final String actionKey) {
		final boolean[] openerArmed = new boolean[] { false };
		final boolean[] activated = new boolean[] { false };
		final AWTEventListener listener = new AWTEventListener() {
			public void eventDispatched(final AWTEvent event) {
				if (!(event instanceof MouseEvent) || !window.isShowing()) {
					return;
				}
				final MouseEvent mouse = (MouseEvent) event;
				if (mouse.getID() != MouseEvent.MOUSE_PRESSED) {
					return;
				}
				final Component source = mouse.getComponent();
				if (source != null && SwingUtilities.isDescendingFrom(source, window)) {
					return;
				}
				if (isOpener(source, actionKey)) {
					openerArmed[0] = true;
					return;
				}
				window.dispose();
			}
		};
		Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.MOUSE_EVENT_MASK);
		window.addWindowListener(new WindowAdapter() {
			@Override
			public void windowActivated(final WindowEvent e) {
				activated[0] = true;
			}

			@Override
			public void windowDeactivated(final WindowEvent e) {
				// Clicks inside this app are handled by the mouse listener.
				// Only an outside application (no opposite Java window) should dismiss here,
				// so opening the palette does not immediately lose focus and close itself.
				if (activated[0] && !openerArmed[0] && e.getOppositeWindow() == null && window.isShowing()) {
					window.dispose();
				}
			}

			@Override
			public void windowClosed(final WindowEvent e) {
				Toolkit.getDefaultToolkit().removeAWTEventListener(listener);
			}
		});
	}

	private static boolean isOpener(final Component source, final String actionKey) {
		if (actionKey == null) {
			return false;
		}
		final String title = TextUtils.removeTranslateComment(TextUtils.getText(actionKey + ".text"));
		for (Component component = source; component != null; component = component.getParent()) {
			if (component instanceof AbstractButton) {
				final Action action = ((AbstractButton) component).getAction();
				if (action instanceof AFreeplaneAction && actionKey.equals(((AFreeplaneAction) action).getKey())) {
					return true;
				}
				if (action != null && actionKey.equals(action.getValue(Action.ACTION_COMMAND_KEY))) {
					return true;
				}
				final String text = ((AbstractButton) component).getText();
				if (title.length() > 0 && title.equals(text)) {
					return true;
				}
			}
			if (component instanceof JComponent) {
				final ActionListener[] listeners = ((JComponent) component).getListeners(ActionListener.class);
				for (int i = 0; i < listeners.length; i++) {
					if (listeners[i] instanceof RibbonActionListener
					        && actionKey.equals(((RibbonActionListener) listeners[i]).getActionKey())) {
						return true;
					}
				}
				try {
					final Object text = component.getClass().getMethod("getText").invoke(component);
					if (title.length() > 0 && title.equals(text)) {
						return true;
					}
				}
				catch (final Exception ignore) {
				}
			}
		}
		return false;
	}
}
