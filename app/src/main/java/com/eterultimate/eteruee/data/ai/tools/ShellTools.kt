package com.eterultimate.eteruee.data.ai.tools

import android.content.Context
import com.eterultimate.eteruee.service.BackgroundShellManager
import com.eterultimate.eteruee.workspace.WorkspaceStorageMounts
import kotlinx.serialization.json.booleanOrNull
import com.eterultimate.eteruee.ai.core.InputSchema
import com.eterultimate.eteruee.ai.core.Tool
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import com.eterultimate.eteruee.linux.LinuxEnvironmentManager
import com.eterultimate.eteruee.shell.LocalShellRunner
import com.eterultimate.eteruee.utils.JsonInstant
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

object ShellTools {

    fun createShellExecuteTool(
        context: Context,
        linuxEnvironmentManager: LinuxEnvironmentManager,
        conversationId: String? = null,
    ): Tool = Tool(
        name = "shell_execute",
        description = """
            Execute a shell command on the local device through EterUee's built-in Termux terminal layer.
            No external Termux app is required. By default, EterUee runs inside the workspace sandbox
            and uses the managed Linux/proot environment when it is installed; otherwise it falls back
            to the app-local Android shell. Ubuntu is available as an installable plugin/runtime option.
            Returns stdout, stderr, exit code, shell path, and working directory.
            Use for local file operations, system info, and app-scoped automation.
        """.trimIndent().replace("\n", " "),
        systemPrompt = { _, _ ->
            WorkspaceStorageMounts.activePaths(context).takeIf { it.isNotEmpty() }
                ?.joinToString(prefix = "User-selected shared storage paths mounted in Linux: ").orEmpty()
        },
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("command", buildJsonObject {
                        put("type", "string")
                        put("description", "The shell command to execute")
                    })
                    put("description", buildJsonObject {
                        put("type", "string")
                        put("description", "Briefly explain what this command does in the user's language")
                    })
                    if (conversationId != null) {
                        put("run_in_background", buildJsonObject {
                            put("type", "boolean")
                            put("description", "Run until completion or explicit stop. Ignores timeout. Use workspace_shell_output to read and workspace_shell_kill to stop.")
                        })
                    }
                    put("workingDir", buildJsonObject {
                        put("type", "string")
                        put("description", "Working directory for the command. Default: EterUee workspace sandbox.")
                    })
                    put("stdin", buildJsonObject {
                        put("type", "string")
                        put("description", "Standard input to pass to the command")
                    })
                    put("timeout", buildJsonObject {
                        put("type", "integer")
                        put("description", "Command execution timeout in seconds (default: 30)")
                        put("default", 30)
                    })
                    put("environment", buildJsonObject {
                        put("type", "string")
                        put("description", "Execution environment: auto, linux, or android. Default: auto")
                        put("default", "auto")
                    })
                    put("distribution", buildJsonObject {
                        put("type", "string")
                        put("description", "Linux distribution for proot execution: arch or ubuntu. Default: arch")
                        put("default", "arch")
                    })
                },
                required = listOf("command")
            )
        },
        needsApproval = true,
        execute = { params ->
            val jsonObject = params.jsonObject
            val command = jsonObject["command"]?.jsonPrimitive?.contentOrNull
                ?: error("command is required")
            val workingDir = jsonObject["workingDir"]?.jsonPrimitive?.contentOrNull
            val stdin = jsonObject["stdin"]?.jsonPrimitive?.contentOrNull
            val timeout = jsonObject["timeout"]?.jsonPrimitive?.intOrNull
                ?: jsonObject["timeout"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                ?: 30
            val environment = jsonObject["environment"]?.jsonPrimitive?.contentOrNull
                ?.lowercase()
                ?.takeIf { it.isNotBlank() }
                ?: "auto"
            val distribution = jsonObject["distribution"]?.jsonPrimitive?.contentOrNull
                ?.lowercase()
                ?.takeIf { it.isNotBlank() }
                ?: "arch"

            val linuxStatus = linuxEnvironmentManager.getStatus(distribution)
            if (environment !in setOf("auto", "linux", "android")) {
                error("environment must be one of: auto, linux, android")
            }

            val background = jsonObject["run_in_background"]?.jsonPrimitive?.booleanOrNull == true
            when {
                background && conversationId != null && (environment != "linux" || linuxStatus.canExecuteLinux) -> {
                    val description = jsonObject["description"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().take(160)
                    val task = BackgroundShellManager.start(context, conversationId, command, description) { output ->
                        if (environment != "android" && linuxStatus.canExecuteLinux) {
                            linuxEnvironmentManager.execute(distribution, command, workingDir, stdin, timeout, output)
                                .also { if (it.fallback) output(it.stderr) }.exitCode
                        } else {
                            LocalShellRunner.execute(context, command, workingDir, stdin, timeout, output).exitCode
                        }
                    }
                    listOf(UIMessagePart.Text(task.toString()))
                }
                environment != "android" && linuxStatus.canExecuteLinux -> {
                    val result = linuxEnvironmentManager.execute(
                        distribution = distribution,
                        command = command,
                        workingDir = workingDir,
                        stdin = stdin,
                        timeoutSeconds = timeout,
                    )
                    listOf(UIMessagePart.Text(JsonInstant.encodeToString(result)))
                }

                environment == "linux" -> {
                    listOf(UIMessagePart.Text(JsonInstant.encodeToString(linuxStatus)))
                }

                else -> {
                    val result = LocalShellRunner.execute(
                        context = context,
                        command = command,
                        workingDir = workingDir,
                        stdin = stdin,
                        timeoutSeconds = timeout,
                    )

                    val payload = buildJsonObject {
                        put("stdout", result.stdout)
                        put("stderr", result.stderr)
                        put("exitCode", result.exitCode)
                        put("executor", result.executor)
                        put("shell", result.shell)
                        put("workingDir", result.workingDir)
                        put("command", command)
                        put("linux", JsonInstant.encodeToJsonElement(linuxStatus))
                    }
                    listOf(UIMessagePart.Text(payload.toString()))
                }
            }
        }
    )

    fun backgroundTools(conversationId: String): List<Tool> = listOf(false, true).map { stop ->
        Tool(
            name = if (stop) "workspace_shell_kill" else "workspace_shell_output",
            description = if (stop) "Stop a background command started by shell_execute."
                else "Read combined stdout and stderr since the previous read, task status and exit code.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("task_id", buildJsonObject {
                            put("type", "string")
                            put("description", "Task id returned by shell_execute")
                        })
                        if (!stop) put("wait", buildJsonObject {
                            put("type", "integer")
                            put("description", "Wait up to this many seconds for completion, 0 to 600 (default 0)")
                        })
                    },
                    required = listOf("task_id"),
                )
            },
            needsApproval = stop,
            execute = {
                val id = it.jsonObject["task_id"]?.jsonPrimitive?.contentOrNull ?: error("task_id is required")
                val result = if (stop) BackgroundShellManager.kill(conversationId, id)
                else BackgroundShellManager.readOutput(conversationId, id, it.jsonObject["wait"]?.jsonPrimitive?.intOrNull ?: 0)
                listOf(UIMessagePart.Text(result.toString()))
            },
        )
    }

    fun createLinuxEnvironmentTool(
        linuxEnvironmentManager: LinuxEnvironmentManager,
    ): Tool = Tool(
        name = "linux_environment",
        description = """
            Inspect or prepare EterUee's managed Linux workspace sandbox for LLM tools.
            Actions: status returns workspace/rootfs/proot readiness; prepare writes the installer helper;
            install downloads the Termux proot runtime and extracts the selected rootfs after approval;
            exec runs a command inside the selected Linux distribution when installation is complete.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", buildJsonObject {
                        put("type", "string")
                        put("description", "Action: status, prepare, install, or exec")
                    })
                    put("command", buildJsonObject {
                        put("type", "string")
                        put("description", "Command to run when action is exec")
                    })
                    put("workingDir", buildJsonObject {
                        put("type", "string")
                        put("description", "Linux working directory for exec. Default: /workspace")
                    })
                    put("stdin", buildJsonObject {
                        put("type", "string")
                        put("description", "Standard input for exec")
                    })
                    put("timeout", buildJsonObject {
                        put("type", "integer")
                        put("description", "Timeout in seconds. Default 60 for exec, up to 600 for install")
                    })
                    put("distribution", buildJsonObject {
                        put("type", "string")
                        put("description", "Linux distribution: arch or ubuntu. Default: arch")
                        put("default", "arch")
                    })
                },
                required = listOf("action")
            )
        },
        needsApproval = true,
        execute = { params ->
            val json = params.jsonObject
            val distribution = json["distribution"]?.jsonPrimitive?.contentOrNull
                ?.lowercase()
                ?.takeIf { it.isNotBlank() }
                ?: "arch"
            when (val action = json["action"]?.jsonPrimitive?.contentOrNull) {
                "status" -> listOf(
                    UIMessagePart.Text(JsonInstant.encodeToString(linuxEnvironmentManager.getStatus(distribution)))
                )

                "prepare" -> listOf(
                    UIMessagePart.Text(
                        JsonInstant.encodeToString(linuxEnvironmentManager.prepareInstallerScript(distribution))
                    )
                )

                "install" -> listOf(
                    UIMessagePart.Text(
                        JsonInstant.encodeToString(
                            linuxEnvironmentManager.install(
                                distribution = distribution,
                                timeoutSeconds = json["timeout"]?.jsonPrimitive?.intOrNull ?: 600,
                            )
                        )
                    )
                )

                "exec" -> {
                    val command = json["command"]?.jsonPrimitive?.contentOrNull
                        ?: error("command is required when action is exec")
                    listOf(
                        UIMessagePart.Text(
                            JsonInstant.encodeToString(
                                linuxEnvironmentManager.execute(
                                    distribution = distribution,
                                    command = command,
                                    workingDir = json["workingDir"]?.jsonPrimitive?.contentOrNull,
                                    stdin = json["stdin"]?.jsonPrimitive?.contentOrNull,
                                    timeoutSeconds = json["timeout"]?.jsonPrimitive?.intOrNull ?: 60,
                                )
                            )
                        )
                    )
                }

                else -> error("action must be one of: status, prepare, install, exec; got $action")
            }
        }
    )
}
