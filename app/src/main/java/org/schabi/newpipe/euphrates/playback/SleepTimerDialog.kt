package org.schabi.newpipe.euphrates.playback

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import org.schabi.newpipe.R
import org.schabi.newpipe.player.Player

object SleepTimerDialog {
    @JvmStatic
    fun show(context: Context, player: Player) {
        val options = arrayOf(
            "15 min",
            "30 min",
            "45 min",
            "60 min",
            context.getString(R.string.euphrates_sleep_timer_end_of_stream),
            context.getString(R.string.euphrates_sleep_timer_custom),
            context.getString(R.string.euphrates_sleep_timer_off)
        )
        val title = if (SleepTimerManager.isActive()) {
            "${context.getString(R.string.euphrates_sleep_timer)} (${SleepTimerManager.remainingMinutesText()})"
        } else {
            context.getString(R.string.euphrates_sleep_timer)
        }

        AlertDialog.Builder(context)
            .setTitle(title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> applyMinutes(context, player, 15)

                    1 -> applyMinutes(context, player, 30)

                    2 -> applyMinutes(context, player, 45)

                    3 -> applyMinutes(context, player, 60)

                    4 -> {
                        SleepTimerManager.startEndOfStream(player)
                        Toast.makeText(
                            context,
                            context.getString(
                                R.string.euphrates_sleep_timer_set,
                                options[4]
                            ),
                            Toast.LENGTH_SHORT
                        ).show()
                    }

                    5 -> showCustomMinutesDialog(context, player)

                    6 -> {
                        SleepTimerManager.cancel()
                        Toast.makeText(
                            context,
                            R.string.euphrates_sleep_timer_cancelled,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            .show()
    }

    private fun applyMinutes(context: Context, player: Player, minutes: Int) {
        SleepTimerManager.startMinutes(player, minutes)
        Toast.makeText(
            context,
            context.getString(R.string.euphrates_sleep_timer_set, "$minutes min"),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showCustomMinutesDialog(context: Context, player: Player) {
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("20")
        }
        AlertDialog.Builder(context)
            .setTitle(R.string.euphrates_sleep_timer_custom)
            .setView(input)
            .setPositiveButton(R.string.ok) { _, _ ->
                val mins = input.text?.toString()?.trim()?.toIntOrNull() ?: 20
                applyMinutes(context, player, mins.coerceIn(1, 720))
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
