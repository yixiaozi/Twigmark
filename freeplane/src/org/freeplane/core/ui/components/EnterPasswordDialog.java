/*
 *  Freeplane - mind map editor
 *  Copyright (C) 2008 Joerg Mueller, Daniel Polansky, Christian Foltin, Dimitry Polivaev
 *
 *  This file is modified by Dimitry Polivaev in 2008.
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 2 of the License, or
 *  (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.freeplane.core.ui.components;

import java.awt.Frame;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.event.ActionEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

import javax.swing.AbstractAction;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.WindowConstants;

import org.freeplane.core.util.TextUtils;

/** */
public class EnterPasswordDialog extends JDialog {
	public static final int CANCEL = -1;
	public static final int OK = 1;
	/**
	 * 
	 */
	private static final long serialVersionUID = 1L;
	private boolean enterTwoPasswords = true;
	private JButton jCancelButton = null;
	private javax.swing.JPanel jContentPane = null;
	private JLabel jLabel = null;
	private JLabel jLabel1 = null;
	private JLabel jLabel2 = null;
	private JButton jOKButton = null;
	private JPasswordField jPasswordField = null;
	private JPasswordField jPasswordField1 = null;
	private JCheckBox rememberPassword = null;
	private StringBuilder password = null;
	private int result = EnterPasswordDialog.CANCEL;

	/**
	 * @deprecated do not use. This is for visual editor only.
	 */
	@Deprecated
	public EnterPasswordDialog() {
	}

	/**
	 * This is the default constructor
	 */
	public EnterPasswordDialog(final Frame frame, final boolean enterTwoPasswords) {
		super(frame, "", true /* =modal */);
		this.enterTwoPasswords = enterTwoPasswords;
		initialize();
	}

	private void cancelPressed() {
		password = null;
		result = EnterPasswordDialog.CANCEL;
		close();
	}

	/**
	 */
	private boolean checkEqualAndMinimumSize() {
		final char[] a1 = jPasswordField.getPassword();
		if (a1.length < 2) {
			return false;
		}
		if (enterTwoPasswords) {
			final char[] a2 = jPasswordField1.getPassword();
			if (a1.length != a2.length) {
				return false;
			}
			for (int i = 0; i < a1.length; i++) {
				if (a1[i] != a2[i]) {
					return false;
				}
			}
		}
		return true;
	}

	private void close() {
		this.dispose();
	}

	/**
	 * This method initializes jButton1
	 *
	 * @return javax.swing.JButton
	 */
	private JButton getJCancelButton() {
		if (jCancelButton == null) {
			jCancelButton = new JButton();
			jCancelButton.setAction(new AbstractAction() {
				/**
				 * 
				 */
				private static final long serialVersionUID = 1L;

				public void actionPerformed(final ActionEvent e) {
					cancelPressed();
				}
			});
			jCancelButton.setText(TextUtils.getText("accessories/plugins/EncryptNode.properties_7"));
		}
		return jCancelButton;
	}

	/**
	 * This method initializes jContentPane
	 *
	 * @return javax.swing.JPanel
	 */
	private javax.swing.JPanel getJContentPane() {
		if (jContentPane == null) {
			jLabel1 = new JLabel(TextUtils.getText("accessories/plugins/EncryptNode.properties_3"));
			jLabel = new JLabel(TextUtils.getText("accessories/plugins/EncryptNode.properties_2"));
			final javax.swing.JPanel form = new javax.swing.JPanel(new GridBagLayout());
			final GridBagConstraints labelConstraints = new GridBagConstraints();
			labelConstraints.gridx = 0;
			labelConstraints.gridy = 0;
			labelConstraints.anchor = GridBagConstraints.WEST;
			labelConstraints.insets = new java.awt.Insets(0, 0, 8, 8);
			final GridBagConstraints fieldConstraints = new GridBagConstraints();
			fieldConstraints.gridx = 1;
			fieldConstraints.gridy = 0;
			fieldConstraints.weightx = 1;
			fieldConstraints.fill = GridBagConstraints.HORIZONTAL;
			fieldConstraints.insets = new java.awt.Insets(0, 0, 8, 0);
			form.add(jLabel, labelConstraints);
			form.add(getJPasswordField(), fieldConstraints);
			if (enterTwoPasswords) {
				final GridBagConstraints secondLabel = (GridBagConstraints) labelConstraints.clone();
				secondLabel.gridy = 1;
				final GridBagConstraints secondField = (GridBagConstraints) fieldConstraints.clone();
				secondField.gridy = 1;
				secondField.insets = new java.awt.Insets(0, 0, 0, 0);
				form.add(jLabel1, secondLabel);
				form.add(getJPasswordField1(), secondField);
			}
			rememberPassword = new JCheckBox(TextUtils.getText("EnterPasswordDialog.remember", "\u8bb0\u4f4f\u5bc6\u7801"));
			rememberPassword.setVisible(false);
			final javax.swing.JPanel buttons = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 8, 0));
			buttons.add(getJOKButton());
			buttons.add(getJCancelButton());
			final javax.swing.JPanel bottom = new javax.swing.JPanel(new java.awt.BorderLayout());
			bottom.setBorder(javax.swing.BorderFactory.createEmptyBorder(16, 0, 0, 0));
			bottom.add(rememberPassword, java.awt.BorderLayout.WEST);
			bottom.add(buttons, java.awt.BorderLayout.EAST);
			jContentPane = new javax.swing.JPanel(new java.awt.BorderLayout());
			jContentPane.setBorder(javax.swing.BorderFactory.createEmptyBorder(16, 16, 12, 16));
			jContentPane.add(form, java.awt.BorderLayout.CENTER);
			jContentPane.add(bottom, java.awt.BorderLayout.SOUTH);
			getRootPane().setDefaultButton(getJOKButton());
		}
		return jContentPane;
	}

	/**
	 * This method initializes jButton
	 *
	 * @return javax.swing.JButton
	 */
	private JButton getJOKButton() {
		if (jOKButton == null) {
			jOKButton = new JButton();
			jOKButton.setAction(new AbstractAction() {
				/**
				 * 
				 */
				private static final long serialVersionUID = 1L;

				public void actionPerformed(final ActionEvent e) {
					okPressed();
				}
			});
			jOKButton.setText(TextUtils.getText("accessories/plugins/EncryptNode.properties_6"));
		}
		return jOKButton;
	}

	/**
	 * This method initializes jPasswordField
	 *
	 * @return javax.swing.JPasswordField
	 */
	private JPasswordField getJPasswordField() {
		if (jPasswordField == null) {
			jPasswordField = new JPasswordField(24);
		}
		return jPasswordField;
	}

	/**
	 * This method initializes jPasswordField1
	 *
	 * @return javax.swing.JPasswordField
	 */
	private JPasswordField getJPasswordField1() {
		if (jPasswordField1 == null) {
			jPasswordField1 = new JPasswordField(24);
		}
		return jPasswordField1;
	}

	/**
	 * @return Returns the password.
	 */
	public StringBuilder getPassword() {
		return password;
	}

	/**
	 * @return Returns the result.
	 */
	public int getResult() {
		return result;
	}

	/** Show the checkbox that stores this password for later Ctrl+L. */
	public void offerRememberPassword() {
		getJContentPane();
		rememberPassword.setVisible(true);
		pack();
		setLocationRelativeTo(getOwner());
	}

	public boolean isRememberPassword() {
		return rememberPassword != null && rememberPassword.isVisible() && rememberPassword.isSelected();
	}

	/**
	 * This method initializes this
	 *
	 * @return void
	 */
	private void initialize() {
		this.setTitle(TextUtils.getText("accessories/plugins/EncryptNode.properties_4", "\u8f93\u5165\u4f60\u7684\u5bc6\u7801"));
		this.setContentPane(getJContentPane());
		pack();
		setMinimumSize(getSize());
		setLocationRelativeTo(getOwner());
		setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
		addWindowListener(new WindowAdapter() {
			@Override
			public void windowClosing(final WindowEvent we) {
				cancelPressed();
			}
		});
	}

	private void okPressed() {
		if (!checkEqualAndMinimumSize()) {
			JOptionPane.showMessageDialog(this, TextUtils.getText("accessories/plugins/EncryptNode.properties_1"));
			return;
		}
		password = new StringBuilder();
		password.append(jPasswordField.getPassword());
		result = EnterPasswordDialog.OK;
		close();
	}
}
