package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 37 轮（Agent 试点）：计算器——手写递归下降解析器求值算术表达式。
 * 不用 ScriptEngine（Android 无内置 JS 引擎）也绝不 eval 任何动态代码；支持
 * + - * / % ^ 括号、函数（sqrt/sin/cos/tan/abs/ln/log/exp/round/floor/ceil）与常量 pi/e。
 */
class CalculatorTool : AgentTool {
    override val name = "calculator"
    override val description =
        "计算数学表达式。支持加减乘除、取余(%)、幂(^)、括号、函数 sqrt/sin/cos/tan/abs/ln/log/exp/round/floor/ceil 与常量 pi/e。" +
            "参数 expression 传入完整表达式字符串，例如 \"(1+2)*3\" 或 \"sqrt(2)^2\"。"
    override val parametersJson =
        """{"type":"object","properties":{"expression":{"type":"string","description":"数学表达式，如 (1+2)*3 / sqrt(2) / log(1000)"}},"required":["expression"]}"""

    override suspend fun execute(argsJson: String): ToolExecutionResult {
        val expression = try {
            (Json.parseToJsonElement(argsJson) as? JsonObject)
                ?.get("expression")?.jsonPrimitive?.content?.trim()
        } catch (e: Exception) {
            return ToolExecutionResult(false, "参数解析失败：${e.message}")
        } ?: return ToolExecutionResult(false, "缺少 expression 参数")
        if (expression.isEmpty() || expression.length > 200) {
            return ToolExecutionResult(false, "表达式为空或过长（上限 200 字符）")
        }
        return try {
            val value = Parser(expression.replace('×', '*').replace('÷', '/')).parse()
            val formatted = format(value)
            ToolExecutionResult(true, "$expression = $formatted")
        } catch (e: Exception) {
            ToolExecutionResult(false, "表达式无法计算：${e.message ?: "语法错误"}")
        }
    }

    private fun format(value: Double): String =
        if (value == value.toLong().toDouble() && kotlin.math.abs(value) < 1e15) {
            value.toLong().toString()
        } else {
            value.toString()
        }

    /** 递归下降：expr(+/-) → term(* / %) → unary → power(^, 右结合) → primary(数/常量/函数/括号)。 */
    private class Parser(private val src: String) {
        private var pos = 0

        fun parse(): Double {
            val v = expr()
            skipSpaces()
            if (pos < src.length) throw IllegalArgumentException("位置 $pos 处有多余字符 '${src[pos]}'")
            return v
        }

        private fun expr(): Double {
            var v = term()
            while (true) {
                skipSpaces()
                when {
                    peek('+') -> { pos++; v += term() }
                    peek('-') -> { pos++; v -= term() }
                    else -> return v
                }
            }
        }

        private fun term(): Double {
            var v = unary()
            while (true) {
                skipSpaces()
                when {
                    peek('*') -> { pos++; v *= unary() }
                    peek('/') -> {
                        pos++
                        val d = unary()
                        if (d == 0.0) throw IllegalArgumentException("除数为 0")
                        v /= d
                    }
                    peek('%') -> {
                        pos++
                        val d = unary()
                        if (d == 0.0) throw IllegalArgumentException("取余模数为 0")
                        v %= d
                    }
                    else -> return v
                }
            }
        }

        private fun unary(): Double {
            skipSpaces()
            return when {
                peek('-') -> { pos++; -unary() }
                peek('+') -> { pos++; unary() }
                else -> power()
            }
        }

        private fun power(): Double {
            val base = primary()
            skipSpaces()
            if (peek('^')) {
                pos++
                return Math.pow(base, unary()) // 右结合：2^3^2 = 2^9
            }
            return base
        }

        private fun primary(): Double {
            skipSpaces()
            if (peek('(')) {
                pos++
                val v = expr()
                skipSpaces()
                if (!peek(')')) throw IllegalArgumentException("缺少右括号")
                pos++
                return v
            }
            if (Character.isDigit(current()) || current() == '.') return number()
            // 标识符：常量或函数（必须截到 pos——substring(start) 会把整个尾部当标识符）
            val start = pos
            while (pos < src.length && (src[pos].isLetterOrDigit() || src[pos] == '_')) pos++
            val id = src.substring(start, pos)
            return when (id) {
                "pi", "PI", "π" -> Math.PI
                "e", "E" -> Math.E
                "sqrt" -> Math.sqrt(arg(id))
                "sin" -> Math.sin(arg(id))
                "cos" -> Math.cos(arg(id))
                "tan" -> Math.tan(arg(id))
                "abs" -> kotlin.math.abs(arg(id))
                "ln" -> kotlin.math.ln(arg(id))
                "log" -> Math.log10(arg(id))
                "exp" -> Math.exp(arg(id))
                "round" -> kotlin.math.round(arg(id))
                "floor" -> kotlin.math.floor(arg(id))
                "ceil" -> kotlin.math.ceil(arg(id))
                else -> throw IllegalArgumentException("无法识别的标识符 '$id'")
            }
        }

        /** 函数参数：必须是括号表达式。 */
        private fun arg(funcName: String): Double {
            skipSpaces()
            if (!peek('(')) throw IllegalArgumentException("$funcName 后缺少括号参数")
            pos++
            val v = expr()
            skipSpaces()
            if (!peek(')')) throw IllegalArgumentException("$funcName 缺少右括号")
            pos++
            return v
        }

        private fun number(): Double {
            val start = pos
            while (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) pos++
            // 必须截到 pos——substring(start) 会把整个尾部塞进数字（"42*42" → 非法数字）
            val text = src.substring(start, pos)
            return text.toDoubleOrNull() ?: throw IllegalArgumentException("非法数字 '$text'")
        }

        private fun current(): Char = if (pos < src.length) src[pos] else ' '

        private fun peek(c: Char): Boolean = pos < src.length && src[pos] == c

        private fun skipSpaces() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }
}
