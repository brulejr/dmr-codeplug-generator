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

package io.brulejr.pluginapi

import io.brulejr.pluginapi.parameter.ParameterValues

/**
 * Anything the application can load as a plugin. Each plugin module declares its plugins as
 * `@Bean`s in its own auto-configuration (ADR-0001); the `plugin` feature collects them.
 */
interface Plugin {
    val descriptor: PluginDescriptor

    /**
     * Checks [params], already read against the descriptor's specs, as a whole: what one spec cannot say, such as
     * a regular expression that must compile (ADR-0049). Returns a message per parameter key, read after the
     * field's label ("line 2: ..."); empty when the values are fine.
     */
    fun check(params: ParameterValues): Map<String, String> = emptyMap()
}
