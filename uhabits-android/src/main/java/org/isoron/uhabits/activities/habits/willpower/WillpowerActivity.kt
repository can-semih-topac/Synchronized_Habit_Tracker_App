/*
 * Copyright (C) 2026 Can Semih Topaç
 *
 * This file is part of Alışkanlık+, which is based on Loop Habit Tracker.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.isoron.uhabits.activities.habits.willpower

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import org.isoron.uhabits.HabitsApplication
import org.isoron.uhabits.R
import org.isoron.uhabits.activities.AndroidThemeSwitcher
import org.isoron.uhabits.core.commands.Command
import org.isoron.uhabits.core.commands.CommandRunner
import org.isoron.uhabits.core.models.HabitList
import org.isoron.uhabits.core.preferences.Preferences
import org.isoron.uhabits.core.ui.screens.habits.show.views.ScoreCardPresenter
import org.isoron.uhabits.core.ui.screens.habits.willpower.WillpowerPresenter
import org.isoron.uhabits.databinding.WillpowerActivityBinding
import org.isoron.uhabits.utils.applyBottomInset
import org.isoron.uhabits.utils.applyRootViewInsets
import org.isoron.uhabits.utils.applyToolbarInsets
import org.isoron.uhabits.utils.closeIfNotRoot
import org.isoron.uhabits.utils.setupToolbar

/** Charts of the overall score. Nothing can be edited here, because everything is computed. */
class WillpowerActivity : AppCompatActivity(), CommandRunner.Listener, ScoreCardPresenter.Screen {

    private lateinit var binding: WillpowerActivityBinding
    private lateinit var commandRunner: CommandRunner
    private lateinit var habitList: HabitList
    private lateinit var preferences: Preferences
    private lateinit var themeSwitcher: AndroidThemeSwitcher
    private var shownSpinnerPosition = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val component = (application as HabitsApplication).component
        commandRunner = component.commandRunner
        habitList = component.habitList
        preferences = component.preferences
        themeSwitcher = AndroidThemeSwitcher(this, preferences)
        themeSwitcher.apply()

        binding = WillpowerActivityBinding.inflate(layoutInflater)
        binding.toolbar.applyToolbarInsets()
        binding.root.applyRootViewInsets()
        binding.linearLayout.applyBottomInset()
        binding.historyCard.hideEditButton()
        binding.scoreCard.setListener(ScoreCardPresenter(preferences, this))
        setContentView(binding.root)
        binding.root.setupToolbar(
            toolbar = binding.toolbar,
            title = getString(R.string.willpower),
            color = WillpowerPresenter.COLOR,
            theme = themeSwitcher.currentTheme
        )
    }

    override fun onSupportNavigateUp(): Boolean = closeIfNotRoot() || super.onSupportNavigateUp()

    override fun onResume() {
        super.onResume()
        commandRunner.addListener(this)
        update()
    }

    override fun onPause() {
        commandRunner.removeListener(this)
        super.onPause()
    }

    override fun onCommandFinished(command: Command) = update()

    override fun updateWidgets() = Unit

    /** Called when an interval is selected, which also happens when the spinner is first shown. */
    override fun refresh() {
        if (preferences.scoreCardSpinnerPosition != shownSpinnerPosition) update()
    }

    private fun update() {
        shownSpinnerPosition = preferences.scoreCardSpinnerPosition
        val state = WillpowerPresenter.buildState(habitList, preferences, themeSwitcher.currentTheme)
        binding.overviewCard.setState(state.overview)
        binding.scoreCard.setState(state.scores)
        binding.historyCard.setState(state.history)
        binding.streakCard.setState(state.streaks)
        binding.streakCard.visibility =
            if (state.streaks.bestStreaks.isEmpty()) View.GONE else View.VISIBLE
    }
}
