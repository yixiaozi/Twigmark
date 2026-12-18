package org.freeplane.features.help;

import java.awt.event.ActionEvent;

import org.freeplane.core.ui.AFreeplaneAction;
import org.freeplane.core.ui.components.UITools;

public class TwigmarkManualAction extends AFreeplaneAction {
	private static final long serialVersionUID = 1L;

	public TwigmarkManualAction() {
		super("TwigmarkManualAction");
	}

	public void actionPerformed(final ActionEvent e) {
		TwigmarkManualDialog.showDialog(UITools.getFrame());
	}
}
