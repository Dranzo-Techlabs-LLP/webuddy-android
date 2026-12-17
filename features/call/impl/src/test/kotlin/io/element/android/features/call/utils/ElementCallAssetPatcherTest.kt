/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.call.utils

import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.impl.utils.ElementCallAssetPatcher
import org.junit.Test

class ElementCallAssetPatcherTest {
    private val jsPath = "/element-call/assets/index-BAfhaCa-.js"
    private val cssPath = "/element-call/assets/index-DFVSEvlE.css"

    @Test
    fun `only Element Call's bundles are patched`() {
        assertThat(ElementCallAssetPatcher.needsPatching(jsPath)).isTrue()
        assertThat(ElementCallAssetPatcher.needsPatching(cssPath)).isTrue()
        assertThat(ElementCallAssetPatcher.needsPatching("/element-call/index.html")).isFalse()
        assertThat(ElementCallAssetPatcher.needsPatching("/element-call/assets/left_call-BbqmRgnC.mp3")).isFalse()
    }

    @Test
    fun `the ring lasts 60 seconds instead of 30`() {
        val js = """var c={notification_type:n,sender_ts:Date.now(),lifetime:3e4};var other={lifetime:3e4};"""

        val patched = ElementCallAssetPatcher.patch(jsPath, js)

        assertThat(patched).contains("sender_ts:Date.now(),lifetime:6e4")
        assertThat(patched).doesNotContain("sender_ts:Date.now(),lifetime:3e4")
        // Only the ring's lifetime changes.
        assertThat(patched).contains("var other={lifetime:3e4}")
    }

    @Test
    fun `leaving doesn't wait forever for the leave sound`() {
        val js = "catch(r){}await n;try{await t.api.transport.send(Ri.HangupCall,{})}catch(r){}"

        val patched = ElementCallAssetPatcher.patch(jsPath, js)

        assertThat(patched).isEqualTo(
            "catch(r){}await Promise.race([n,new Promise(e=>setTimeout(e,2e3))]);try{await t.api.transport.send(Ri.HangupCall,{})}catch(r){}"
        )
    }

    @Test
    fun `the handset overlay is hidden`() {
        val css = "._overlay_5vxkn_1{position:fixed;inset:0}"

        val patched = ElementCallAssetPatcher.patch(cssPath, css)

        assertThat(patched).startsWith(css)
        assertThat(patched).contains("._overlay_5vxkn_1{display:none!important}")
    }

    @Test
    fun `stylesheets without the overlay are unchanged`() {
        val css = ".other{color:red}"

        assertThat(ElementCallAssetPatcher.patch(cssPath, css)).isEqualTo(css)
    }
}
