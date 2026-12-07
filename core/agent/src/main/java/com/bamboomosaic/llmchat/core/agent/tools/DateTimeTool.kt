package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * 37 轮（Agent 试点）：时间/日历查询——当前日期、星期、时间、时区、年内进度、本月天数。
 * 零参数（设备本地时区）。java.time 与 core/domain jvmShared 同口径使用。
 */
class DateTimeTool : AgentTool {
    override val name = "time_now"
    override val description =
        "获取设备当前时间与日历信息：日期、星期、时刻、时区、今年第几天/第几周、本月天数。" +
            "任何需要知道\"现在几点/今天几号/星期几\"的场景都必须调用本工具，不要猜测时间。"
    override val parametersJson = """{"type":"object","properties":{},"required":[]}"""

    override suspend fun execute(argsJson: String): ToolExecutionResult {
        val now = LocalDateTime.now()
        val date = now.toLocalDate()
        val time = now.toLocalTime()
        val weekdayCn = when (date.dayOfWeek.value) {
            1 -> "星期一"; 2 -> "星期二"; 3 -> "星期三"; 4 -> "星期四"
            5 -> "星期五"; 6 -> "星期六"; else -> "星期日"
        }
        val dayOfYear = date.dayOfYear
        val isLeap = date.isLeapYear
        val daysInYear = if (isLeap) 366 else 365
        val weekOfYear = date.get(WeekFields.of(Locale.CHINA).weekOfWeekBasedYear())
        val daysInMonth = date.lengthOfMonth()
        val monthEnd = date.withDayOfMonth(daysInMonth)
        val daysUntilMonthEnd = ChronoUnit.DAYS.between(date, monthEnd)
        val formatted = StringBuilder().apply {
            append("当前时间：")
            append(date.format(DateTimeFormatter.ISO_LOCAL_DATE))
            append(' ')
            append(time.truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_LOCAL_TIME))
            append('\n')
            append(weekdayCn)
            append("；时区：")
            append(java.util.TimeZone.getDefault().id)
            append('\n')
            append("今年：$yearText，第 $dayOfYear 天（第 $weekOfYear 周），年进度 ${dayOfYear * 100 / daysInYear}%\n")
            append("本月：${date.monthValue} 月，共 $daysInMonth 天，距月底还有 $daysUntilMonthEnd 天")
        }
        return ToolExecutionResult(true, formatted.toString())
    }

    private val yearText: String
        get() = LocalDate.now().year.toString() + " 年"
}
