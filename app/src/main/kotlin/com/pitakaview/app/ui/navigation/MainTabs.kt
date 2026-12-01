package com.pitakaview.app.ui.navigation

import com.pitakaview.app.ui.components.BottomBarItem
import com.pitakaview.app.ui.icons.FitakaIcons
import com.pitakaview.app.ui.icons.icon
import com.pitakaview.app.ui.theme.Section

/** The Calendar tab's place: after Home and the five sections (owner, 2026-12-01: a new tab at the bottom). */
val CALENDAR_TAB: Int = 1 + Section.entries.size

/**
 * Home, the five sections, then Calendar. Seven tabs share a phone's width; BottomBarFitTest checks every
 * label still fits on one line at 390 dp, the owner's phone.
 */
val MainTabs = listOf(BottomBarItem("Home", FitakaIcons.Home)) +
    Section.entries.map { BottomBarItem(it.label, it.icon, it) } +
    BottomBarItem("Calendar", FitakaIcons.Calendar)
