/*******************************************************************************
 * Copyright (c) 2008, 2011 IBM Corporation and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *     IBM Corporation - initial API and implementation
 *******************************************************************************/
package org.eclipse.jdt.internal.ui.preferences.cleanup;

import java.util.Map;

import org.eclipse.swt.SWT;

import org.eclipse.jdt.ui.cleanup.CleanUpOptions;

import org.eclipse.jdt.internal.ui.fix.AbstractCleanUp;
import org.eclipse.jdt.internal.ui.fix.MapCleanUpOptions;

public abstract class AbstractCleanUpTabPage extends CleanUpTabPage {

	private AbstractCleanUp[] fPreviewCleanUps;
	private Map<String, String> fValues;
	private int[] fPreviewLineStarts;
	private int fPreviewTotalLines;
	private int[] fSectionLineStarts;
	private int fSectionCount;

	public AbstractCleanUpTabPage() {
		super();
	}

	protected abstract AbstractCleanUp[] createPreviewCleanUps(Map<String, String> values);

	/*
	 * @see org.eclipse.jdt.internal.ui.preferences.cleanup.CleanUpTabPage#setWorkingValues(java.util.Map)
	 */
	@Override
	public void setWorkingValues(Map<String, String> workingValues) {
		super.setWorkingValues(workingValues);
		fValues= workingValues;
		setOptions(new MapCleanUpOptions(workingValues));
	}

	/*
	 * @see org.eclipse.jdt.internal.ui.preferences.cleanup.ICleanUpTabPage#setOptions(org.eclipse.jdt.internal.ui.fix.CleanUpOptions)
	 */
	@Override
	public void setOptions(CleanUpOptions options) {
	}

	/*
	 * @see org.eclipse.jdt.internal.ui.preferences.cleanup.ICleanUpTabPage#getPreview()
	 */
	@Override
	public String getPreview() {
		if (fPreviewCleanUps == null) {
			fPreviewCleanUps= createPreviewCleanUps(fValues);
		}

		fPreviewLineStarts= new int[fPreviewCleanUps.length];
		StringBuilder buf= new StringBuilder();
		int currentLine= 0;
		for (int i= 0; i < fPreviewCleanUps.length; i++) {
			fPreviewLineStarts[i]= currentLine;
			String preview= fPreviewCleanUps[i].getPreview();
			buf.append(preview);
			buf.append("\n"); //$NON-NLS-1$ One free line between each code sample,
			// in most cases the preview variants should always have the same number of lines
			for (int j= 0; j < preview.length(); j++) {
				if (preview.charAt(j) == '\n') {
					currentLine++;
				}
			}
			currentLine++;
		}
		fPreviewTotalLines= currentLine;
		String previewText= buf.toString();
		computeSections(previewText);
		return previewText;
	}

	private void computeSections(String previewText) {
		String[] lines= previewText.split("\n", -1); //$NON-NLS-1$
		int count= 0;
		boolean prevBlank= true;
		for (String line : lines) {
			if (!line.isBlank() && prevBlank) {
				count++;
			}
			prevBlank= line.isBlank();
		}
		fSectionLineStarts= new int[count];
		fSectionCount= count;
		int idx= 0;
		prevBlank= true;
		for (int i= 0; i < lines.length; i++) {
			if (!lines[i].isBlank() && prevBlank) {
				fSectionLineStarts[idx++]= i;
			}
			prevBlank= lines[i].isBlank();
		}
	}

	protected void setPreviewCleanUpIndex(int cleanupIndex, ButtonPreference... prefs) {
		for (ButtonPreference pref : prefs) {
			if (pref.getControl() != null) {
				pref.getControl().addListener(SWT.Selection, _ ->
						pref.getControl().getDisplay().asyncExec(() -> {
							if (!pref.getControl().isDisposed()) {
								scrollToCleanUpPreview(cleanupIndex);
							}
						}));
			}
		}
	}

	protected void setPreviewSection(int sectionIndex, ButtonPreference... prefs) {
		for (ButtonPreference pref : prefs) {
			if (pref.getControl() != null) {
				pref.getControl().addListener(SWT.Selection, _ ->
						pref.getControl().getDisplay().asyncExec(() -> {
							if (!pref.getControl().isDisposed()) {
								scrollToPreviewSection(sectionIndex);
							}
						}));
			}
		}
	}

	private void scrollToPreviewSection(int sectionIndex) {
		if (fSectionLineStarts == null || sectionIndex < 0 || sectionIndex >= fSectionCount) {
			return;
		}
		int startLine= fSectionLineStarts[sectionIndex];
		int endLine;
		if (sectionIndex + 1 < fSectionCount) {
			endLine= fSectionLineStarts[sectionIndex + 1] - 2;
			if (endLine < startLine) {
				endLine= startLine;
			}
		} else {
			endLine= fPreviewTotalLines > 0 ? fPreviewTotalLines - 1 : startLine;
		}
		int midLine= (startLine + endLine) / 2;
		scrollPreviewToLine(midLine);
	}

	private void scrollToCleanUpPreview(int cleanupIndex) {
		if (fPreviewLineStarts == null || cleanupIndex < 0 || cleanupIndex >= fPreviewLineStarts.length) {
			return;
		}
		int startLine= fPreviewLineStarts[cleanupIndex];
		int endLine;
		if (cleanupIndex + 1 < fPreviewLineStarts.length) {
			endLine= fPreviewLineStarts[cleanupIndex + 1] - 1;
		} else {
			endLine= fPreviewTotalLines > 0 ? fPreviewTotalLines - 1 : startLine;
		}
		int midLine= (startLine + endLine) / 2;
		scrollPreviewToLine(midLine);
	}

}
