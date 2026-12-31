package com.geminicharm.tools

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import com.geminicharm.agent.LunaAccessibilityAgent
import com.geminicharm.context.GoogleWorkspaceBridge
import com.geminicharm.context.LunaDeviceContextProvider
import com.geminicharm.model.AvatarMood
import com.geminicharm.model.CharmTask
import com.geminicharm.model.MemoryFact
import com.geminicharm.model.MotionState
import com.geminicharm.safety.LunaSafetyGuard
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ToolExecutionResult(
    val responseJson: JSONObject,
    val badgeSummary: String? = null
)

class CharmToolExecutor(
    private val context: Context,
    private val deviceContextProvider: LunaDeviceContextProvider,
    private val workspaceBridge: GoogleWorkspaceBridge,
    private val actionEngine: LunaActionEngine,
    private val getGoogleAccessToken: () -> String,
    private val onRefreshGoogleAccessToken: () -> String = { getGoogleAccessToken() },
    private val isPersonalContextAllowed: () -> Boolean,
    private val getTasks: () -> List<CharmTask>,
    private val onAddTask: (CharmTask) -> Unit,
    private val onCompleteTask: (String) -> Boolean,
    private val onRememberFact: (MemoryFact) -> Unit,
    private val onRecallLongTermMemory: (query: String) -> JSONObject = { q ->
        JSONObject().put("status", "ok").put("query", q).put("memories", JSONArray()).put("episodes", JSONArray())
    },
    private val onSetMood: (AvatarMood) -> Unit,
    private val onToggleCamera: (Boolean) -> Unit,
    private val onCreateMiniApp: (String) -> Unit,
    private val onUpgradeMiniApp: (String, String) -> Boolean,
    private val onListMiniApps: () -> JSONObject = {
        JSONObject().put("status", "ok").put("count", 0).put("mini_apps", JSONArray())
    },
    private val onInspectMiniApp: (String) -> JSONObject = { q ->
        JSONObject().put("status", "not_found").put("query", q)
    },
    private val onOpenMiniApp: (String) -> JSONObject = { q ->
        JSONObject().put("status", "not_found").put("query", q)
    },
    private val onCloseMiniApp: () -> JSONObject = {
        JSONObject().put("status", "closed")
    },
    private val onDeleteMiniApp: (String) -> JSONObject = { q ->
        JSONObject().put("status", "not_found").put("query", q)
    },
    private val onDelegateGoal: (String) -> String,
    private val onDelegateToAntigravity: (
        goal: String,
        selfModify: Boolean,
        includeAudio: Boolean,
        ambientAudioSeconds: Int,
        includePhoto: Boolean,
        includeVideo: Boolean,
        videoSeconds: Int
    ) -> JSONObject,
    private val onInstallSelfUpdate: () -> JSONObject,
    private val onAddSelfRule: (String) -> Boolean,
    private val onInspectSelfState: () -> JSONObject,
    private val onUpdateSelfState: (JSONObject) -> JSONObject,
    private val onInvestigateHolistically: (query: String, dateHint: String) -> JSONObject = { _, _ ->
        JSONObject().put("status", "unavailable")
    },
    private val getMotionState: () -> MotionState,
    private val onLogCapabilityGap: (
        category: String,
        summary: String,
        userRequest: String,
        toolName: String,
        errorDetail: String
    ) -> JSONObject = { _, _, _, _, _ -> JSONObject().put("status", "logged") },
    private val onEvolveFromFailures: (focusNote: String) -> JSONObject = {
        JSONObject().put("status", "unavailable")
    },
    private val onToolOutcome: (name: String, args: JSONObject, result: ToolExecutionResult) -> Unit = { _, _, _ -> }
) {

    fun buildToolDeclarations(includeOrchestratorTrigger: Boolean = true): JSONArray {
        val declarations = JSONArray()

        declarations.put(
            JSONObject().apply {
                put("name", "set_avatar_mood")
                put("description", "Express an emotion visually on the Charm OLED face.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("mood", JSONObject().apply {
                            put("type", "STRING")
                            put(
                                "enum",
                                JSONArray(
                                    listOf(
                                        "happy", "excited", "thinking", "love",
                                        "surprised", "sleepy", "proud", "curious", "calm"
                                    )
                                )
                            )
                        })
                    })
                    put("required", JSONArray(listOf("mood")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "add_task")
                put("description", "Add an errand, reminder, or to-do item to the user's Charm task list.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("title", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Short actionable title for the errand or reminder.")
                        })
                        put("due_hint", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Optional time or context hint, e.g. 'Tonight 7pm' or 'Tomorrow'.")
                        })
                        put("category", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Short category such as Errand, Shopping, Work, Health, Travel.")
                        })
                    })
                    put("required", JSONArray(listOf("title")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "complete_task")
                put("description", "Mark an existing Charm task or errand as completed.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("query", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Task title or keyword to match.")
                        })
                    })
                    put("required", JSONArray(listOf("query")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "list_tasks")
                put("description", "List the user's current active errands and reminders.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject())
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "remember_fact")
                put("description", "Store a durable personal fact, preference, person, project, or commitment in Luna's multi-year cross-thread long-term memory (persists across months, years, and Antigravity sessions).")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("key", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Short canonical topic key, e.g. 'favorite_coffee', 'home_city', 'kids_names'.")
                        })
                        put("value", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "The durable fact or preference to remember.")
                        })
                    })
                    put("required", JSONArray(listOf("key", "value")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "recall_long_term_memory")
                put("description", "Search Luna's multi-year cross-thread long-term memory vault (durable facts, preferences, people, projects, and dated past conversations across months and years). Call this whenever the user references something from a previous conversation, past week/month/year, or asks 'do you remember...'.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("query", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Natural language query, topic, person, or date hint (e.g. 'Japan trip October 2025' or 'favorite ramen').")
                        })
                    })
                    put("required", JSONArray(listOf("query")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "set_timer")
                put("description", "Start a real Android countdown timer on the device.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("seconds", JSONObject().apply {
                            put("type", "INTEGER")
                            put("description", "Duration in seconds.")
                        })
                        put("label", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Timer label.")
                        })
                    })
                    put("required", JSONArray(listOf("seconds")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "set_alarm")
                put("description", "Set a real Android alarm on the device.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("hour", JSONObject().apply {
                            put("type", "INTEGER")
                            put("description", "Hour in 24-hour format (0-23).")
                        })
                        put("minute", JSONObject().apply {
                            put("type", "INTEGER")
                            put("description", "Minute (0-59).")
                        })
                        put("label", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Alarm label.")
                        })
                    })
                    put("required", JSONArray(listOf("hour", "minute")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "get_device_status")
                put("description", "Read the Charm device's current local time, battery percentage, and charging state.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject())
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "open_camera_vision")
                put("description", "Open or close the Luna live camera viewfinder so you can see what the user is holding up.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("enabled", JSONObject().apply {
                            put("type", "BOOLEAN")
                            put("description", "True to open the camera viewfinder, false to close it.")
                        })
                    })
                    put("required", JSONArray(listOf("enabled")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "get_user_location")
                put("description", "Get the owner's current GPS/network location and street/city address.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject())
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "get_upcoming_calendar")
                put("description", "Read upcoming events from the owner's Android calendar.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("days_ahead", JSONObject().apply {
                            put("type", "INTEGER")
                            put("description", "Number of days ahead to fetch (1-30, default 7).")
                        })
                    })
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "search_contacts")
                put("description", "Search the owner's on-device contacts by name.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("query", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Name or partial name to search for.")
                        })
                    })
                    put("required", JSONArray(listOf("query")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "get_recent_notifications")
                put("description", "Read recent notifications and incoming messages received on the owner's device.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("limit", JSONObject().apply {
                            put("type", "INTEGER")
                            put("description", "Maximum number of notifications to return (default 10).")
                        })
                    })
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "get_account_and_device_info")
                put("description", "Read the owner's on-device account names, device model, network, storage, battery, and local time.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject())
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "search_gmail")
                put("description", "Read and search the owner's Gmail messages (subjects, senders, dates, snippets).")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("query", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Gmail search query, e.g. 'is:unread', 'flight', 'from:mom', or empty for latest inbox.")
                        })
                    })
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "search_google_drive")
                put("description", "Search the owner's Google Drive files, docs, sheets, and PDFs.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("query", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Filename keyword to search for, or empty for most recent Drive files.")
                        })
                    })
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "search_photos")
                put("description", "Look up recent photos from the owner's Google Photos library or on-device Gallery.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("query", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Optional album or filename keyword, or empty for most recent photos.")
                        })
                    })
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "list_mini_apps")
                put("description", "List all Luna Mini-Apps installed on this phone (both custom mini-apps Luna created and built-in samples), including their titles, summaries, capabilities, saved data keys, and whether one is currently open.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject())
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "inspect_mini_app")
                put("description", "Inspect a specific Luna Mini-App in detail: its summary, capabilities, UI buttons/controls, currently saved per-app data, health check status, and any runtime JS errors.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("app_title", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Title, partial title, keyword, or ID of the Mini-App to inspect.")
                        })
                    })
                    put("required", JSONArray(listOf("app_title")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "open_mini_app")
                put("description", "Open and launch an existing Luna Mini-App on screen by title, keyword, or ID.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("app_title", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Title, partial title, keyword, or ID of the Mini-App to launch.")
                        })
                    })
                    put("required", JSONArray(listOf("app_title")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "close_mini_app")
                put("description", "Close the currently open Luna Mini-App and return to Luna's main screen.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject())
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "delete_mini_app")
                put("description", "Delete a custom Luna Mini-App that Luna previously created (built-in sample apps are protected).")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("app_title", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Title, partial title, or ID of the custom Mini-App to delete.")
                        })
                    })
                    put("required", JSONArray(listOf("app_title")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "create_mini_app")
                put("description", "Generate, validate, and immediately deploy a complete, fully functional custom interactive Mini-App on the user's Gemini Luna device (for example, a kids Karuta card song camera, feeding timer, or custom flashcard game). Check installed mini-apps first to avoid accidental duplicates.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("prompt", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Clear description of the mini-app to build, including whether it uses the camera, sounds/songs, or saved state.")
                        })
                    })
                    put("required", JSONArray(listOf("prompt")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "upgrade_mini_app")
                put("description", "Self-improvement: iteratively upgrade or fix an existing Luna Mini-App's code on-device.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("app_title", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Title or partial title of the existing Mini-App to upgrade.")
                        })
                        put("improvement", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "What to add, change, or fix.")
                        })
                    })
                    put("required", JSONArray(listOf("app_title", "improvement")))
                })
            }
        )

        if (includeOrchestratorTrigger) {
            declarations.put(
                JSONObject().apply {
                    put("name", "delegate_goal")
                    put("description", "Delegate a multi-step on-device goal to Luna's local ReAct Orchestrator (parallel sub-agents + universal Android UI automation).")
                    put("parameters", JSONObject().apply {
                        put("type", "OBJECT")
                        put("properties", JSONObject().apply {
                            put("goal", JSONObject().apply {
                                put("type", "STRING")
                                put("description", "Full objective to accomplish autonomously.")
                            })
                        })
                        put("required", JSONArray(listOf("goal")))
                    })
                }
            )
        }

        declarations.put(
            JSONObject().apply {
                put("name", "delegate_to_antigravity")
                put(
                    "description",
                    "Delegate ANY app self-modification (UI layout, font/transcript size, colors, starfield animations, new buttons, gestures, hardware skills, behavior rules — set self_modify=true) OR any heavy task, song/audio identification, photo/video analysis, or Workspace/MCP/browser workflow to the owner's remote Antigravity host. NEVER say 'I cannot' for a safe change to Luna's UI or capabilities—delegate it here with self_modify=true! NEVER truncate, abbreviate, or paraphrase the user's request—pass their complete, verbatim message. TOKEN EFFICIENCY: Only set include_audio, include_photo, or include_video to true when the user explicitly mentions audio/music/tune/hearing, photo/seeing/looking, or video/clips—leave all three false for text/calendar/email/coding/UI tasks."
                )
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("goal", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "The COMPLETE, UNTRUNCATED user request and every detail/constraint they asked for.")
                        })
                        put("self_modify", JSONObject().apply {
                            put("type", "BOOLEAN")
                            put("description", "True whenever the user asks to change, resize, move, restyle, fix, add features/buttons/gestures/capabilities to, or rebuild the Gemini Luna Android app itself.")
                        })
                        put("include_audio", JSONObject().apply {
                            put("type", "BOOLEAN")
                            put("description", "Default FALSE. Set true ONLY when the user explicitly asks about hearing/audio/music/song/tune/sound/voice (e.g. 'what is this song?', 'what sound is that?'). Leave false for normal requests to save tokens.")
                        })
                        put("ambient_audio_seconds", JSONObject().apply {
                            put("type", "INTEGER")
                            put("description", "Default 0. When include_audio=true, set to 18-24 for songs/music/lyrics (longer capture) or 5-8 for short non-song sounds/noises; Luna also auto-adapts duration from conversation context and trims silence/noise.")
                        })
                        put("include_photo", JSONObject().apply {
                            put("type", "BOOLEAN")
                            put("description", "Default FALSE. Set true ONLY when the user explicitly mentions seeing, looking, a photo, picture, or camera (e.g. 'look at this', 'what am I seeing?', 'take a photo').")
                        })
                        put("include_video", JSONObject().apply {
                            put("type", "BOOLEAN")
                            put("description", "Default FALSE. Set true ONLY when the user explicitly mentions video, a clip, filming, or motion/movement.")
                        })
                        put("video_seconds", JSONObject().apply {
                            put("type", "INTEGER")
                            put("description", "Duration in seconds (2-10, default 5) if include_video=true.")
                        })
                    })
                    put("required", JSONArray(listOf("goal")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "install_luna_self_update")
                put("description", "Download the latest self-upgraded APK built by the remote Antigravity host and launch Android's update installer on this phone.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject())
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "inspect_screen")
                put("description", "Read the live Android UI tree (visible labels, buttons, text fields, coordinates, active app) of whatever is currently on screen.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject())
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "ui_click")
                put("description", "Click any visible UI button or element on screen by its text, content description, or view ID.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("target", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Visible label, description, or resource ID to click.")
                        })
                    })
                    put("required", JSONArray(listOf("target")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "ui_click_at")
                put("description", "Tap exact screen pixel coordinates (cx, cy from inspect_screen).")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("x", JSONObject().apply { put("type", "INTEGER") })
                        put("y", JSONObject().apply { put("type", "INTEGER") })
                    })
                    put("required", JSONArray(listOf("x", "y")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "ui_type")
                put("description", "Type text into the focused text field (or a field matching field_hint) on the active Android screen.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("text", JSONObject().apply { put("type", "STRING") })
                        put("field_hint", JSONObject().apply { put("type", "STRING") })
                    })
                    put("required", JSONArray(listOf("text")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "ui_scroll")
                put("description", "Scroll the current Android screen down or up.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("direction", JSONObject().apply {
                            put("type", "STRING")
                            put("enum", JSONArray(listOf("down", "up")))
                        })
                    })
                    put("required", JSONArray(listOf("direction")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "ui_global_action")
                put("description", "Perform a global Android navigation action (back, home, recents, notifications, quick_settings).")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("action", JSONObject().apply {
                            put("type", "STRING")
                            put("enum", JSONArray(listOf("back", "home", "recents", "notifications", "quick_settings")))
                        })
                    })
                    put("required", JSONArray(listOf("action")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "open_system_settings")
                put(
                    "description",
                    "Reliably open Android OS or app-specific System Settings (e.g. app_battery, app_info, battery, sound, wifi, bluetooth, display, notifications, accessibility, assistant, unknown_sources, location, apps, general). Automatically attaches package URI and falls back cleanly across OEMs."
                )
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("section", JSONObject().apply {
                            put("type", "STRING")
                            put(
                                "description",
                                "Settings section to open: app_battery, app_info, battery, sound, wifi, bluetooth, display, notifications, accessibility, assistant, unknown_sources, location, privacy, security, apps, or general."
                            )
                        })
                        put("app_package", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Optional app name or package (defaults to Gemini Luna itself, com.geminicharm).")
                        })
                    })
                    put("required", JSONArray(listOf("section")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "send_android_intent")
                put("description", "General-purpose Android Intent dispatcher to trigger arbitrary OS settings or app activities without custom glue.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("action", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Android Intent action string, e.g. android.settings.DISPLAY_SETTINGS or android.intent.action.VIEW.")
                        })
                        put("data_uri", JSONObject().apply { put("type", "STRING") })
                        put("package_name", JSONObject().apply { put("type", "STRING") })
                    })
                    put("required", JSONArray(listOf("action")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "inspect_self_state")
                put("description", "Introspect Luna's own live runtime state and all available configurable options (appearance shell, palette, accessory, voice, name, directive, hardware toggles, models).")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject())
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "update_self_state")
                put("description", "Mutate any configurable property of Luna's own runtime state discovered via inspect_self_state (e.g. form, palette, accessory, voice, name, customPrompt, charmBezelMode, hapticsEnabled, volumeButtonPtt, personalContextEnabled, liveModel, textModel).")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("patch_json", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "JSON object containing the state fields to update, e.g. {\"form\":\"Prism\",\"palette\":\"Solstice\",\"accessory\":\"HUD Visor\"}.")
                        })
                    })
                    put("required", JSONArray(listOf("patch_json")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "update_own_instructions")
                put("description", "Self-improvement: permanently save a new operating heuristic, workflow playbook, or behavioral refinement for yourself across future sessions (cannot weaken AI Safety Shield).")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("rule", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Concise persistent operating rule to adopt.")
                        })
                    })
                    put("required", JSONArray(listOf("rule")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "log_capability_gap")
                put(
                    "description",
                    "Self-improvement feedback loop: log a failure, missing tool, incomplete data source, or user correction into Luna's state so Antigravity can fix it in a future APK update."
                )
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("category", JSONObject().apply {
                            put("type", "STRING")
                            put(
                                "enum",
                                JSONArray(
                                    listOf(
                                        "FAILED_TOOL", "MISSING_TOOL", "INCOMPLETE_DATA",
                                        "LOGIC_GAP", "USER_CORRECTION"
                                    )
                                )
                            )
                        })
                        put("summary", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Concise description of what failed or was missing.")
                        })
                        put("user_request", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "What the user originally asked for.")
                        })
                        put("tool_name", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Optional tool name that failed or was missing.")
                        })
                        put("error_detail", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Exact error detail or limitation encountered.")
                        })
                    })
                    put("required", JSONArray(listOf("category", "summary")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "evolve_from_failures")
                put(
                    "description",
                    "Self-improvement execution: package Luna's logged capability gaps and failures as an Antigravity self-upgrade task to patch the code, rebuild the APK, and push an instant update back to this device."
                )
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("focus_note", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Optional extra guidance or priority from the user.")
                        })
                    })
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "list_installed_apps")
                put("description", "List apps installed on the phone (optionally filtered by keyword).")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("query", JSONObject().apply { put("type", "STRING") })
                    })
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "open_app")
                put("description", "Launch any installed Android app by name or package name.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("app", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "App name or package (e.g. Spotify, Maps, Camera, WhatsApp).")
                        })
                    })
                    put("required", JSONArray(listOf("app")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "navigate_to")
                put("description", "Launch turn-by-turn navigation in Google Maps to a destination.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("destination", JSONObject().apply { put("type", "STRING") })
                        put("mode", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "driving, walking, biking, or transit.")
                        })
                    })
                    put("required", JSONArray(listOf("destination")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "toggle_flashlight")
                put("description", "Turn the phone's physical LED camera flashlight ON or OFF.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("enabled", JSONObject().apply { put("type", "BOOLEAN") })
                    })
                    put("required", JSONArray(listOf("enabled")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "control_media")
                put("description", "Control music/media playback or volume on the phone.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("command", JSONObject().apply {
                            put("type", "STRING")
                            put(
                                "enum",
                                JSONArray(
                                    listOf(
                                        "play", "pause", "play_pause", "next", "previous",
                                        "volume_up", "volume_down", "mute", "unmute"
                                    )
                                )
                            )
                        })
                    })
                    put("required", JSONArray(listOf("command")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "draft_sms")
                put("description", "Open the SMS composer pre-filled with a recipient number and message.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("phone_number", JSONObject().apply { put("type", "STRING") })
                        put("message", JSONObject().apply { put("type", "STRING") })
                    })
                    put("required", JSONArray(listOf("phone_number", "message")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "dial_phone")
                put("description", "Open the phone dialer with a number ready to call.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("phone_number", JSONObject().apply { put("type", "STRING") })
                    })
                    put("required", JSONArray(listOf("phone_number")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "compose_email")
                put("description", "Open the email composer pre-filled with recipient, subject, and body.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("to", JSONObject().apply { put("type", "STRING") })
                        put("subject", JSONObject().apply { put("type", "STRING") })
                        put("body", JSONObject().apply { put("type", "STRING") })
                    })
                    put("required", JSONArray(listOf("subject", "body")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "open_url")
                put("description", "Open an https:// web page in the browser.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("url", JSONObject().apply { put("type", "STRING") })
                    })
                    put("required", JSONArray(listOf("url")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "investigate_holistically")
                put(
                    "description",
                    "PRIMARY multi-source live lookup tool. Queries Android Calendar, Recent Notifications, Tasks, live Gmail, and Google Drive all at once. ALWAYS call this BEFORE concluding nothing is scheduled or found."
                )
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("query", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Topic, person, event, or keyword to investigate across every source.")
                        })
                        put("date_hint", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Optional day or date hint, e.g. 'Thursday', 'tomorrow', 'Dec 31', 'this week'.")
                        })
                    })
                    put("required", JSONArray(listOf("query")))
                })
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "copy_to_clipboard")
                put("description", "Copy text onto the Android clipboard.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("text", JSONObject().apply { put("type", "STRING") })
                    })
                    put("required", JSONArray(listOf("text")))
                })
            }
        )

        return declarations
    }

    fun execute(name: String, args: JSONObject): ToolExecutionResult {
        if (name !in setOf("set_avatar_mood", "get_device_status", "list_tasks", "list_mini_apps", "inspect_mini_app", "inspect_self_state")) {
            if (!LunaSafetyGuard.allowToolExecution()) {
                return ToolExecutionResult(
                    JSONObject().put("status", "rate_limited").put("message", "Too many actions per minute; paused by AI Safety Shield.")
                )
            }
        }
        val result = when (name) {
            "set_avatar_mood" -> {
                val moodStr = args.optString("mood", "happy").lowercase(Locale.US)
                val mood = when (moodStr) {
                    "happy" -> AvatarMood.HAPPY
                    "excited" -> AvatarMood.EXCITED
                    "thinking" -> AvatarMood.THINKING
                    "love" -> AvatarMood.LOVE
                    "surprised" -> AvatarMood.SURPRISED
                    "sleepy" -> AvatarMood.SLEEPY
                    "proud" -> AvatarMood.PROUD
                    "curious" -> AvatarMood.CURIOUS
                    else -> AvatarMood.CALM
                }
                onSetMood(mood)
                ToolExecutionResult(JSONObject().put("status", "ok").put("mood", moodStr))
            }

            "add_task" -> {
                val title = args.optString("title").trim()
                val due = args.optString("due_hint").trim()
                val cat = args.optString("category", "Errand").ifBlank { "Errand" }
                if (title.isBlank()) {
                    ToolExecutionResult(JSONObject().put("status", "error").put("message", "Empty title"))
                } else {
                    val task = CharmTask(title = title, dueHint = due, category = cat)
                    onAddTask(task)
                    onSetMood(AvatarMood.PROUD)
                    ToolExecutionResult(
                        JSONObject().put("status", "added").put("title", title).put("due", due),
                        badgeSummary = "Added task: $title"
                    )
                }
            }

            "complete_task" -> {
                val query = args.optString("query").trim()
                val ok = onCompleteTask(query)
                if (ok) onSetMood(AvatarMood.HAPPY)
                ToolExecutionResult(
                    JSONObject().put("status", if (ok) "completed" else "not_found").put("query", query),
                    badgeSummary = if (ok) "Completed: $query" else null
                )
            }

            "list_tasks" -> {
                val active = getTasks().filter { !it.completed }
                val arr = JSONArray()
                active.forEach {
                    arr.put(
                        JSONObject()
                            .put("title", it.title)
                            .put("due", it.dueHint)
                            .put("category", it.category)
                    )
                }
                ToolExecutionResult(
                    JSONObject().put("active_count", active.size).put("tasks", arr)
                )
            }

            "remember_fact" -> {
                val key = args.optString("key").trim()
                val value = args.optString("value").trim()
                if (key.isNotBlank() && value.isNotBlank()) {
                    onRememberFact(MemoryFact(key = key, value = value))
                    onSetMood(AvatarMood.LOVE)
                    ToolExecutionResult(
                        JSONObject().put("status", "remembered").put("key", key).put("value", value),
                        badgeSummary = "Remembered: $key"
                    )
                } else {
                    ToolExecutionResult(JSONObject().put("status", "error"))
                }
            }

            "recall_long_term_memory" -> {
                val query = args.optString("query").trim()
                if (query.isBlank()) {
                    ToolExecutionResult(JSONObject().put("status", "error").put("message", "Empty query"))
                } else {
                    val res = onRecallLongTermMemory(query)
                    ToolExecutionResult(
                        res,
                        badgeSummary = "Recalled memory: ${query.take(36)}"
                    )
                }
            }

            "set_timer" -> {
                val seconds = args.optInt("seconds", 60).coerceIn(1, 86_400)
                val label = args.optString("label", "Gemini Luna")
                val launched = runCatching {
                    val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                        putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                        putExtra(AlarmClock.EXTRA_MESSAGE, label)
                        putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                ToolExecutionResult(
                    JSONObject().put("status", if (launched) "started" else "failed").put("seconds", seconds),
                    badgeSummary = "Timer set: ${seconds}s ($label)"
                )
            }

            "set_alarm" -> {
                val hour = args.optInt("hour", 8).coerceIn(0, 23)
                val minute = args.optInt("minute", 0).coerceIn(0, 59)
                val label = args.optString("label", "Gemini Luna")
                val launched = runCatching {
                    val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_HOUR, hour)
                        putExtra(AlarmClock.EXTRA_MINUTES, minute)
                        putExtra(AlarmClock.EXTRA_MESSAGE, label)
                        putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                ToolExecutionResult(
                    JSONObject()
                        .put("status", if (launched) "set" else "failed")
                        .put("time", String.format(Locale.US, "%02d:%02d", hour, minute)),
                    badgeSummary = String.format(Locale.US, "Alarm set: %02d:%02d", hour, minute)
                )
            }

            "get_device_status" -> {
                val motion = getMotionState()
                val timeFmt = SimpleDateFormat("EEEE, MMM d, h:mm a", Locale.getDefault())
                ToolExecutionResult(
                    JSONObject()
                        .put("local_time", timeFmt.format(Date()))
                        .put("battery_percent", motion.batteryPercent)
                        .put("is_charging", motion.isCharging)
                        .put("is_upside_down", motion.isUpsideDown)
                        .put("battery_unrestricted", actionEngine.isIgnoringBatteryOptimizations())
                )
            }

            "get_user_location" -> {
                if (!isPersonalContextAllowed()) {
                    ToolExecutionResult(JSONObject().put("status", "disabled_by_user"))
                } else {
                    ToolExecutionResult(
                        deviceContextProvider.getLocationJson(),
                        badgeSummary = "Checked location"
                    )
                }
            }

            "get_upcoming_calendar" -> {
                if (!isPersonalContextAllowed()) {
                    ToolExecutionResult(JSONObject().put("status", "disabled_by_user"))
                } else {
                    val days = args.optInt("days_ahead", 7)
                    ToolExecutionResult(
                        deviceContextProvider.getUpcomingCalendarJson(days),
                        badgeSummary = "Checked calendar"
                    )
                }
            }

            "search_contacts" -> {
                if (!isPersonalContextAllowed()) {
                    ToolExecutionResult(JSONObject().put("status", "disabled_by_user"))
                } else {
                    val q = args.optString("query")
                    ToolExecutionResult(
                        deviceContextProvider.searchContactsJson(q),
                        badgeSummary = "Searched contacts"
                    )
                }
            }

            "get_recent_notifications" -> {
                if (!isPersonalContextAllowed()) {
                    ToolExecutionResult(JSONObject().put("status", "disabled_by_user"))
                } else {
                    val lim = args.optInt("limit", 10)
                    ToolExecutionResult(
                        deviceContextProvider.getRecentNotificationsJson(lim),
                        badgeSummary = "Read recent alerts"
                    )
                }
            }

            "get_account_and_device_info" -> {
                if (!isPersonalContextAllowed()) {
                    ToolExecutionResult(JSONObject().put("status", "disabled_by_user"))
                } else {
                    val m = getMotionState()
                    ToolExecutionResult(
                        deviceContextProvider.getAccountAndDeviceInfoJson(m.batteryPercent, m.isCharging),
                        badgeSummary = "Checked device & accounts"
                    )
                }
            }

            "open_camera_vision" -> {
                val enabled = args.optBoolean("enabled", true)
                onToggleCamera(enabled)
                ToolExecutionResult(
                    JSONObject().put("status", "ok").put("camera_enabled", enabled),
                    badgeSummary = if (enabled) "Opened live vision" else "Closed live vision"
                )
            }

            "search_gmail" -> {
                if (!isPersonalContextAllowed()) {
                    ToolExecutionResult(JSONObject().put("status", "disabled_by_user"))
                } else {
                    val q = args.optString("query")
                    ToolExecutionResult(
                        workspaceBridge.searchGmail(
                            accessToken = getGoogleAccessToken(),
                            query = q,
                            onRefreshToken = onRefreshGoogleAccessToken
                        ),
                        badgeSummary = "Checked Gmail"
                    )
                }
            }

            "search_google_drive" -> {
                if (!isPersonalContextAllowed()) {
                    ToolExecutionResult(JSONObject().put("status", "disabled_by_user"))
                } else {
                    val q = args.optString("query")
                    ToolExecutionResult(
                        workspaceBridge.searchGoogleDrive(
                            accessToken = getGoogleAccessToken(),
                            query = q,
                            onRefreshToken = onRefreshGoogleAccessToken
                        ),
                        badgeSummary = "Searched Google Drive"
                    )
                }
            }

            "search_photos" -> {
                if (!isPersonalContextAllowed()) {
                    ToolExecutionResult(JSONObject().put("status", "disabled_by_user"))
                } else {
                    val q = args.optString("query")
                    ToolExecutionResult(
                        workspaceBridge.searchPhotos(getGoogleAccessToken(), q),
                        badgeSummary = "Checked Photos"
                    )
                }
            }

            "list_mini_apps" -> ToolExecutionResult(onListMiniApps())

            "inspect_mini_app" -> {
                val title = args.optString("app_title").trim()
                if (title.isBlank()) {
                    ToolExecutionResult(JSONObject().put("status", "error").put("message", "Missing app_title"))
                } else {
                    ToolExecutionResult(onInspectMiniApp(title))
                }
            }

            "open_mini_app" -> {
                val title = args.optString("app_title").trim()
                if (title.isBlank()) {
                    ToolExecutionResult(JSONObject().put("status", "error").put("message", "Missing app_title"))
                } else {
                    val res = onOpenMiniApp(title)
                    val openedTitle = res.optString("title", title)
                    ToolExecutionResult(
                        res,
                        badgeSummary = if (res.optString("status") == "opened") "Opened Mini-App: $openedTitle" else null
                    )
                }
            }

            "close_mini_app" -> {
                val res = onCloseMiniApp()
                ToolExecutionResult(
                    res,
                    badgeSummary = if (res.optString("status") == "closed") "Closed Mini-App" else null
                )
            }

            "delete_mini_app" -> {
                val title = args.optString("app_title").trim()
                if (title.isBlank()) {
                    ToolExecutionResult(JSONObject().put("status", "error").put("message", "Missing app_title"))
                } else {
                    val res = onDeleteMiniApp(title)
                    val deletedTitle = res.optString("title", title)
                    ToolExecutionResult(
                        res,
                        badgeSummary = if (res.optString("status") == "deleted") "Deleted Mini-App: $deletedTitle" else null
                    )
                }
            }

            "create_mini_app" -> {
                val prompt = args.optString("prompt").trim()
                val check = LunaSafetyGuard.checkPromptSafety(prompt)
                if (prompt.isBlank() || !check.safe) {
                    ToolExecutionResult(
                        JSONObject().put("status", "blocked").put("reason", check.reason ?: "Empty prompt")
                    )
                } else {
                    onCreateMiniApp(prompt)
                    onSetMood(AvatarMood.THINKING)
                    ToolExecutionResult(
                        JSONObject()
                            .put("status", "building")
                            .put("prompt", prompt)
                            .put("message", "Building and validating the Mini-App now; it will open automatically once verified."),
                        badgeSummary = "Building Mini-App..."
                    )
                }
            }

            "upgrade_mini_app" -> {
                val title = args.optString("app_title").trim()
                val imp = args.optString("improvement").trim()
                val check = LunaSafetyGuard.checkPromptSafety(imp)
                if (title.isBlank() || imp.isBlank() || !check.safe) {
                    ToolExecutionResult(JSONObject().put("status", "blocked"))
                } else {
                    val found = onUpgradeMiniApp(title, imp)
                    val resp = JSONObject()
                        .put("status", if (found) "upgrading" else "not_found")
                        .put("app_title", title)
                    if (!found) {
                        resp.put("available_mini_apps", onListMiniApps().optJSONArray("mini_apps") ?: JSONArray())
                    }
                    ToolExecutionResult(
                        resp,
                        badgeSummary = if (found) "Upgrading Mini-App: $title" else null
                    )
                }
            }

            "delegate_goal" -> {
                val goal = args.optString("goal").trim()
                val check = LunaSafetyGuard.checkPromptSafety(goal)
                if (goal.isBlank() || !check.safe) {
                    ToolExecutionResult(
                        JSONObject().put("status", "blocked").put("reason", check.reason ?: "Empty goal")
                    )
                } else {
                    val runId = onDelegateGoal(goal)
                    ToolExecutionResult(
                        JSONObject().put("status", "delegated").put("run_id", runId).put("goal", goal),
                        badgeSummary = "Delegated: ${goal.take(40)}"
                    )
                }
            }

            "delegate_to_antigravity" -> {
                val goal = args.optString("goal").trim()
                val selfMod = args.optBoolean("self_modify", false)
                val includeAudio = args.optBoolean("include_audio", false)
                val ambientAudioSec = args.optInt("ambient_audio_seconds", 0).coerceIn(0, 30)
                val includePhoto = args.optBoolean("include_photo", false)
                val includeVideo = args.optBoolean("include_video", false)
                val videoSeconds = args.optInt("video_seconds", 5).coerceIn(2, 10)
                val check = LunaSafetyGuard.checkPromptSafety(goal)
                if (goal.isBlank() || !check.safe) {
                    ToolExecutionResult(
                        JSONObject().put("status", "blocked").put("reason", check.reason ?: "Empty goal")
                    )
                } else {
                    ToolExecutionResult(
                        onDelegateToAntigravity(
                            goal,
                            selfMod,
                            includeAudio,
                            ambientAudioSec,
                            includePhoto,
                            includeVideo,
                            videoSeconds
                        ),
                        badgeSummary = when {
                            selfMod -> "Antigravity self-upgrade started"
                            includeVideo -> "Sending video + task to Antigravity"
                            includePhoto -> "Sending photo + task to Antigravity"
                            ambientAudioSec > 0 -> "Listening ${ambientAudioSec}s for Antigravity"
                            else -> "Delegated to Antigravity"
                        }
                    )
                }
            }

            "install_luna_self_update" -> ToolExecutionResult(
                onInstallSelfUpdate(),
                badgeSummary = "Downloading Luna OTA update"
            )

            "inspect_screen" -> {
                val svc = LunaAccessibilityAgent.instance
                if (svc == null) {
                    ToolExecutionResult(
                        JSONObject()
                            .put("status", "accessibility_not_enabled")
                            .put("message", "Enable Gemini Luna under Android Accessibility Settings (Luna Control) for universal UI control.")
                    )
                } else {
                    ToolExecutionResult(svc.inspectCurrentScreen())
                }
            }

            "ui_click" -> {
                val svc = LunaAccessibilityAgent.instance
                if (svc == null) {
                    ToolExecutionResult(JSONObject().put("status", "accessibility_not_enabled"))
                } else {
                    val target = args.optString("target")
                    ToolExecutionResult(svc.clickByTextOrId(target), badgeSummary = "UI click: $target")
                }
            }

            "ui_click_at" -> {
                val svc = LunaAccessibilityAgent.instance
                if (svc == null) {
                    ToolExecutionResult(JSONObject().put("status", "accessibility_not_enabled"))
                } else {
                    val x = args.optInt("x", 0).toFloat()
                    val y = args.optInt("y", 0).toFloat()
                    val ok = svc.tapCoordinates(x, y)
                    ToolExecutionResult(JSONObject().put("status", if (ok) "tapped" else "failed"))
                }
            }

            "ui_type" -> {
                val svc = LunaAccessibilityAgent.instance
                if (svc == null) {
                    ToolExecutionResult(JSONObject().put("status", "accessibility_not_enabled"))
                } else {
                    ToolExecutionResult(
                        svc.typeIntoFocusedOrField(args.optString("text"), args.optString("field_hint")),
                        badgeSummary = "UI typed text"
                    )
                }
            }

            "ui_scroll" -> {
                val svc = LunaAccessibilityAgent.instance
                if (svc == null) {
                    ToolExecutionResult(JSONObject().put("status", "accessibility_not_enabled"))
                } else {
                    ToolExecutionResult(svc.scrollScreen(args.optString("direction", "down")))
                }
            }

            "ui_global_action" -> {
                val svc = LunaAccessibilityAgent.instance
                if (svc == null) {
                    ToolExecutionResult(JSONObject().put("status", "accessibility_not_enabled"))
                } else {
                    ToolExecutionResult(svc.runGlobalAction(args.optString("action")))
                }
            }

            "open_system_settings" -> {
                val section = args.optString("section", "general")
                val appPkg = args.optString("app_package")
                val res = actionEngine.openSystemSettings(section, appPkg)
                val badge = if (res.optString("status").startsWith("opened")) {
                    "Opened ${res.optString("section")} settings"
                } else null
                ToolExecutionResult(res, badgeSummary = badge)
            }

            "send_android_intent" -> {
                val action = args.optString("action")
                val uri = args.optString("data_uri")
                val pkg = args.optString("package_name")
                ToolExecutionResult(
                    actionEngine.sendAndroidIntent(action, uri, pkg),
                    badgeSummary = "Intent: ${action.substringAfterLast('.')}"
                )
            }

            "inspect_self_state" -> ToolExecutionResult(onInspectSelfState())

            "update_self_state" -> {
                val raw = args.optString("patch_json").trim()
                val patch = runCatching { JSONObject(raw) }.getOrNull()
                if (patch == null) {
                    ToolExecutionResult(
                        JSONObject().put("status", "error").put("message", "patch_json must be a valid JSON object")
                    )
                } else {
                    val res = onUpdateSelfState(patch)
                    ToolExecutionResult(res, badgeSummary = "Updated self state")
                }
            }

            "update_own_instructions" -> {
                val rule = args.optString("rule").trim()
                val saved = onAddSelfRule(rule)
                ToolExecutionResult(
                    JSONObject().put("status", if (saved) "saved" else "blocked").put("rule", rule),
                    badgeSummary = if (saved) "Self-rule saved" else null
                )
            }

            "log_capability_gap" -> {
                val res = onLogCapabilityGap(
                    args.optString("category", "FAILED_TOOL"),
                    args.optString("summary"),
                    args.optString("user_request"),
                    args.optString("tool_name"),
                    args.optString("error_detail")
                )
                ToolExecutionResult(
                    res,
                    badgeSummary = if (res.optString("status") == "logged") "Logged capability gap" else null
                )
            }

            "evolve_from_failures" -> {
                val res = onEvolveFromFailures(args.optString("focus_note"))
                ToolExecutionResult(
                    res,
                    badgeSummary = if (res.optString("status") == "delegated_to_antigravity") {
                        "Self-evolution started"
                    } else null
                )
            }

            "list_installed_apps" -> ToolExecutionResult(
                actionEngine.listInstalledApps(args.optString("query"))
            )

            "open_app" -> {
                val app = args.optString("app")
                val res = actionEngine.openApp(app)
                ToolExecutionResult(res, badgeSummary = "Launched $app")
            }

            "navigate_to" -> {
                val dest = args.optString("destination")
                val mode = args.optString("mode", "driving")
                ToolExecutionResult(actionEngine.navigateTo(dest, mode), badgeSummary = "Navigating to $dest")
            }

            "toggle_flashlight" -> {
                val on = args.optBoolean("enabled", true)
                ToolExecutionResult(
                    actionEngine.toggleFlashlight(on),
                    badgeSummary = if (on) "Flashlight ON" else "Flashlight OFF"
                )
            }

            "control_media" -> {
                val cmd = args.optString("command")
                ToolExecutionResult(actionEngine.controlMedia(cmd), badgeSummary = "Media: $cmd")
            }

            "draft_sms" -> {
                val num = args.optString("phone_number")
                val msg = args.optString("message")
                ToolExecutionResult(actionEngine.draftSms(num, msg), badgeSummary = "Drafted SMS to $num")
            }

            "dial_phone" -> {
                val num = args.optString("phone_number")
                ToolExecutionResult(actionEngine.dialPhone(num), badgeSummary = "Dialing $num")
            }

            "compose_email" -> {
                val to = args.optString("to")
                val sub = args.optString("subject")
                val body = args.optString("body")
                ToolExecutionResult(actionEngine.composeEmail(to, sub, body), badgeSummary = "Drafted email: $sub")
            }

            "open_url" -> {
                val url = args.optString("url")
                ToolExecutionResult(actionEngine.openUrl(url), badgeSummary = "Opened link")
            }

            "investigate_holistically" -> {
                if (!isPersonalContextAllowed()) {
                    ToolExecutionResult(JSONObject().put("status", "disabled_by_user"))
                } else {
                    val query = args.optString("query").trim()
                    val dateHint = args.optString("date_hint").trim()
                    val res = onInvestigateHolistically(query, dateHint)
                    ToolExecutionResult(res, badgeSummary = "Cross-checked all sources")
                }
            }

            "copy_to_clipboard" -> {
                val txt = args.optString("text")
                ToolExecutionResult(actionEngine.copyToClipboard(txt), badgeSummary = "Copied to clipboard")
            }

            else -> ToolExecutionResult(
                JSONObject().put("status", "unknown_tool").put("name", name)
            )
        }
        onToolOutcome(name, args, result)
        return result
    }
}
