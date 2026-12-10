package org.oncraft.script.lua

import org.luaj.vm2.LuaClosure
import org.luaj.vm2.LuaFunction
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.lib.DebugLib

/**
 * Debug library subclass used only to count bytecode instructions.
 *
 * LuaJ calls [onInstruction] once per bytecode while `globals.debuglib != null`, even when no
 * script-visible `debug` table or hook function is installed. The library's call-stack machinery
 * is intentionally disabled: the sandbox never exposes `debug` and only needs the counter.
 */
internal class BudgetDebugLib(private val limit: Int) : DebugLib() {
    var executed: Int = 0
        private set

    override fun onInstruction(pc: Int, v: Varargs, top: Int) {
        executed++
        if (executed > limit) {
            throw ScriptBudgetExceeded(limit)
        }
    }

    override fun onCall(f: LuaFunction) = Unit

    override fun onCall(c: LuaClosure, varargs: Varargs, stack: Array<LuaValue>) = Unit

    override fun onReturn() = Unit

    override fun traceback(level: Int): String = ""
}

internal open class ScriptSandboxException(message: String) : RuntimeException(message)

internal class ScriptBudgetExceeded(limit: Int) :
    ScriptSandboxException("instruction budget of $limit exceeded")

internal class ScriptForbiddenGlobal(name: String) :
    ScriptSandboxException("global '$name' is not available in the sandbox")

internal class ScriptCommandDenied(type: String) :
    ScriptSandboxException("command '$type' is not allowed")

internal class ScriptInvalidArgument(detail: String) :
    ScriptSandboxException(detail)

internal class ScriptLimitExceeded(detail: String) :
    ScriptSandboxException(detail)

internal class ScriptHostFailed(detail: String, cause: Throwable? = null) :
    RuntimeException(detail, cause)
