/*
 * Copyright (c) 2026 Jon Brule (KC1ZDJ) <brulejr@gmail.com>
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package io.brulejr.generation

/**
 * One way to see a recipe's codeplug in the preview (ADR-0044): [RAW], [COMMON], or one of the
 * recipe's targets by its `plugin/profile` value.
 *
 * @property value what `?view=` takes
 * @property label what the Codeplug card's menu shows
 * @property edited whether the view shows hand edits of its own layer (ADR-0045): the common
 *   layer's for the common view, the radio's for a radio's
 */
data class PreviewView(val value: String, val label: String, val edited: Boolean = false) {
    /** Whether this is a radio's view, fitted and prepared for one of the recipe's targets. */
    val radio: Boolean get() = value != RAW && value != COMMON

    companion object {
        /** Selected and expanded, before the transform chain. */
        const val RAW = "raw"

        /** After the transform chain, for no radio: the default. */
        const val COMMON = "common"
    }
}
