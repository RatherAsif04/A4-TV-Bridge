package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class TvUserProfileItem(
    val userId: Int,
    val name: String,
    val isRestricted: Boolean,
    val isGuest: Boolean,
    val isRunning: Boolean
)

internal fun parseTvUserProfiles(rawOutput: String): List<TvUserProfileItem> {
    val users = mutableListOf<TvUserProfileItem>()
    val pattern = Regex("""UserInfo\{(\d+):([^:]+):([0-9a-fA-F]+)\}(.*)""")
    for (rawLine in rawOutput.lineSequence()) {
        val m = pattern.find(rawLine.trim()) ?: continue
        val id = m.groupValues[1].toIntOrNull() ?: continue
        val name = m.groupValues[2].trim().ifEmpty { "User $id" }
        val flags = m.groupValues[3].toIntOrNull(16) ?: 0
        val tail = m.groupValues[4].lowercase()
        val isRestricted = (flags and 0x08) != 0 || tail.contains("restricted")
        val isGuest = (flags and 0x04) != 0 || tail.contains("guest")
        val isRunning = tail.contains("running")
        users += TvUserProfileItem(id, name, isRestricted, isGuest, isRunning)
    }
    return users
}

internal fun TvConnection.readTvUserProfiles(): List<TvUserProfileItem> {
    val raw = command("pm list users 2>/dev/null || dumpsys user 2>/dev/null | grep 'UserInfo{'").text
    return parseTvUserProfiles(raw)
}

internal fun TvConnection.createRestrictedTvUser(name: String, isGuest: Boolean = false): String {
    val safeName = name.trim().replace(Regex("""[^A-Za-z0-9 _-]"""), "").take(24).ifEmpty { "Kids" }
    val flag = if (isGuest) "--guest" else "--restricted"
    return command("pm create-user $flag \"$safeName\" 2>&1 || true").text
}

internal fun TvConnection.switchTvUser(userId: Int): String =
    command("am switch-user $userId 2>&1 || true").text

internal fun TvConnection.removeTvUser(userId: Int): String {
    if (userId == 0) return "Cannot delete primary owner user"
    return command("pm remove-user $userId 2>&1 || true").text
}

internal fun BridgeActivity.multiUserProfilePage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Multi-User & Restricted Guest Profiles",
        "Inspect Android TV user profiles, create a restricted Kids or Guest profile, and switch users over ADB"
    )
    capabilityBanner(TvFeature.MULTI_USER)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
    }

    val host = column()
    host.addView(text("Reading Android TV multi-user profiles…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadUsers() {
        tvTask({ readTvUserProfiles() }) { users ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            val createCard = outlinedCard(field, radius = 18, stroke = 1)
            createCard.addView(text("Create Restricted / Guest Profile", 15, bold = true))
            createCard.addView(text(
                "Creates an isolated Android TV profile with separate watch history, recommendations, and app access.",
                12,
                muted
            ).apply { setPadding(0, px(3), 0, px(8)) })
            val nameInput = input("Profile name (e.g. Kids Room or Guests)").apply {
                setSingleLine()
                setPadding(px(12), px(10), px(12), px(10))
            }
            createCard.addView(nameInput, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })
            val createBtns = listOf(
                button("Create Restricted User", emphasis = true) {
                    val name = nameInput.text.toString().ifBlank { "Kids Profile" }
                    tvTask({ createRestrictedTvUser(name, isGuest = false) }) { out ->
                        if (out.contains("Success", ignoreCase = true) || out.contains("id=", ignoreCase = true)) {
                            report("Created restricted profile '$name'.", NoticeTone.SUCCESS)
                        } else {
                            report(out.take(140).ifBlank { "OEM ROM blocked creating multi-user profiles." }, NoticeTone.INFO)
                        }
                        loadUsers()
                    }
                },
                button("Create Guest Profile") {
                    val name = nameInput.text.toString().ifBlank { "Guest" }
                    tvTask({ createRestrictedTvUser(name, isGuest = true) }) { out ->
                        if (out.contains("Success", ignoreCase = true) || out.contains("id=", ignoreCase = true)) {
                            report("Created guest profile '$name'.", NoticeTone.SUCCESS)
                        } else {
                            report(out.take(140).ifBlank { "OEM ROM blocked guest profile creation." }, NoticeTone.INFO)
                        }
                        loadUsers()
                    }
                }
            )
            adaptiveGrid(createCard, createBtns, compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 380)
            host.addView(createCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(14)
            })

            host.addView(sectionLabel("TV Profiles (${users.size})"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            if (users.isEmpty()) {
                val empty = outlinedCard(field, radius = 16, stroke = 1)
                empty.addView(text("No user profiles returned by pm list users.", 13, muted))
                host.addView(empty, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                return@tvTask
            }

            users.forEach { user ->
                val cardView = outlinedCard(if (user.isRunning) tint else field, radius = 16, stroke = 1)
                val badgeTag = when {
                    user.userId == 0 -> "Owner (ID 0)"
                    user.isGuest -> "Guest (ID ${user.userId})"
                    user.isRestricted -> "Restricted (ID ${user.userId})"
                    else -> "User (ID ${user.userId})"
                }
                cardView.addView(text(user.name, 15, bold = true))
                cardView.addView(text(
                    "$badgeTag · ${if (user.isRunning) "Running" else "Stopped"}",
                    12,
                    if (user.isRunning) accent else muted,
                    bold = user.isRunning
                ).apply { setPadding(0, px(2), 0, px(8)) })

                val rowBtns = mutableListOf(
                    button("Switch To", emphasis = !user.isRunning) {
                        tvTask({ switchTvUser(user.userId) }) { out ->
                            val failed = out.contains("Error", true) || out.contains("Exception", true) || out.contains("Failed", true)
                            report(
                                if (!failed) "Switched TV to ${user.name} (ID ${user.userId})."
                                else out.take(140).ifBlank { "TV firmware blocked switching to user ${user.userId}." },
                                if (!failed) NoticeTone.SUCCESS else NoticeTone.ERROR
                            )
                            loadUsers()
                        }
                    }
                )
                if (user.userId != 0) {
                    rowBtns += button("Remove") {
                        confirm("Remove '${user.name}'?", "Deletes this secondary profile and its cached app data from the TV.") {
                            tvTask({ removeTvUser(user.userId) }) { out ->
                                val ok = out.contains("Success", true) || (!out.contains("Error", true) && !out.contains("Exception", true) && !out.contains("Failed", true) && !out.contains("Cannot", true))
                                report(
                                    if (ok) "Removed profile ${user.name}."
                                    else out.take(140).ifBlank { "TV firmware blocked removing user ${user.userId}." },
                                    if (ok) NoticeTone.SUCCESS else NoticeTone.ERROR
                                )
                                loadUsers()
                            }
                        }
                    }
                }
                adaptiveGrid(cardView, rowBtns, compactCols = 2, wideCols = 2, gapDp = 8, rowGapDp = 6, compactThresholdDp = 340)
                host.addView(cardView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }
        }
    }

    loadUsers()
}
