package com.example.aitools;

import com.baobab.core.ai.BaobabAiNoRecords;
import com.baobab.core.ai.BaobabAiTools;
import java.time.LocalDate;
import org.springframework.ai.tool.annotation.Tool;

/** An app's assistant tools, outside Baobab's packages: one says it reads nothing, one says nothing. */
@BaobabAiTools
public class ShiftTools {
    @Tool(description = "Shifts worked this week.")
    public int shiftsWorked(String employee) {
        return 5;
    }

    @Tool(description = "The weekday of a date.")
    @BaobabAiNoRecords
    public String weekday(String date) {
        return LocalDate.parse(date).getDayOfWeek().toString();
    }
}
