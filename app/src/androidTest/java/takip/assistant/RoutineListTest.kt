// SPDX-License-Identifier: AGPL-3.0-or-later
package takip.assistant

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class RoutineListTest {
    @get:Rule val compose = createComposeRule()

    @Test fun lastRowRemainsReachableAndCanBeChecked() {
        val rows = List(100) { RoutineItem(text = "Task ${it + 1}") }
        var state by mutableStateOf(Routine(title = "Tasks", dateType = RoutineDateType.NONE, items = rows))
        compose.setContent {
            RoutineDetailBottomSheet(
                routine = state,
                onDismiss = {},
                onToggleItem = { id ->
                    state = state.copy(items = state.items.map {
                        if (it.id == id) it.copy(isChecked = !it.isChecked) else it
                    })
                },
                onCompleteRoutine = {},
                onDeleteRoutine = {},
                tr = { it }
            )
        }
        compose.onNode(hasScrollAction()).performScrollToIndex(99)
        compose.onNodeWithText("Task 100").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(state.items.last().isChecked) }
        compose.onNode(hasScrollAction()).performScrollToIndex(0)
        compose.onNodeWithText("Task 1").assertIsDisplayed()
        compose.runOnIdle { assertFalse(state.items.first().isChecked) }
    }
}
