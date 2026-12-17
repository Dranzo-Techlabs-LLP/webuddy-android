/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.call.impl.utils

/**
 * Clariva: adjusts the embedded Element Call as the WebView loads it (see [WebViewWidgetMessageInterceptor]),
 * matching the iOS app:
 *
 * - Rings for 60 s instead of 30 s. Element Call's caller hangs up when its ring's lifetime runs out,
 *   hard-coded to 30 s in the matrix-js-sdk bundled in it. An iPhone answered from the Lock Screen only
 *   joins once it's unlocked and Clariva is opened, which often takes longer, so the caller gave up first.
 *   The receiving apps also ring for the lifetime they're sent.
 * - Hides the "Handset Mode" overlay, which covers the whole call whenever the earpiece is the output.
 *   The phone's proximity sensor already turns the screen off at the ear.
 * - Waits at most 2 s for the sound it plays on leaving. It only tells the app that the call is over once that
 *   sound has ended, which never happens if the phone's audio stalls: a blank call screen stayed open.
 *
 * These rely on Element Call 0.16.3's build output: after updating Element Call, check that its `index-*.js`
 * still has [RING_LIFETIME_ORIGINAL] and [LEAVE_SOUND_ORIGINAL], and its `index-*.css` [HANDSET_OVERLAY_CLASS].
 */
object ElementCallAssetPatcher {
    const val RING_LIFETIME_ORIGINAL = "sender_ts:Date.now(),lifetime:3e4"
    const val RING_LIFETIME_PATCHED = "sender_ts:Date.now(),lifetime:6e4"
    const val LEAVE_SOUND_ORIGINAL = "await n;try{await t.api.transport.send(Ri.HangupCall,{})}"
    const val LEAVE_SOUND_PATCHED =
        "await Promise.race([n,new Promise(e=>setTimeout(e,2e3))]);try{await t.api.transport.send(Ri.HangupCall,{})}"
    const val HANDSET_OVERLAY_CLASS = "_overlay_5vxkn_1"

    private const val ASSETS_PATH = "/element-call/assets/index-"

    /** Whether the file at this URL path is one of Element Call's bundles that may need patching. */
    fun needsPatching(path: String): Boolean {
        return path.startsWith(ASSETS_PATH) && (path.endsWith(".js") || path.endsWith(".css"))
    }

    fun patch(path: String, content: String): String = when {
        path.endsWith(".js") -> content
            .replace(RING_LIFETIME_ORIGINAL, RING_LIFETIME_PATCHED)
            .replace(LEAVE_SOUND_ORIGINAL, LEAVE_SOUND_PATCHED)
        path.endsWith(".css") && content.contains(".$HANDSET_OVERLAY_CLASS{") -> {
            content + "\n.$HANDSET_OVERLAY_CLASS{display:none!important}\n"
        }
        else -> content
    }
}
