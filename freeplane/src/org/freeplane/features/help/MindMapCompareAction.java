package org.freeplane.features.help;

import java.awt.event.ActionEvent;
import java.io.File;

import org.freeplane.core.ui.AFreeplaneAction;
import org.freeplane.core.ui.components.UITools;
import org.freeplane.features.map.MapModel;
import org.freeplane.features.mode.Controller;

public class MindMapCompareAction extends AFreeplaneAction {
	private static final long serialVersionUID = 1L;

	public MindMapCompareAction() {
		super("MindMapCompareAction");
	}

	public void actionPerformed(final ActionEvent e) {
		File current = null;
		final Controller controller = Controller.getCurrentController();
		if (controller != null) {
			final MapModel map = controller.getMap();
			if (map != null) {
				current = map.getFile();
			}
		}
		MindMapCompareDialog.showDialog(UITools.getFrame(), current);
	}
}
