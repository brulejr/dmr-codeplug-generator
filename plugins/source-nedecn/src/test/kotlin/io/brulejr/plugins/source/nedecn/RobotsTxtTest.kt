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

package io.brulejr.plugins.source.nedecn

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class RobotsTxtTest {

    @Test
    fun `the group naming the agent wins over the star group`() {
        val text = "User-agent: *\nDisallow: /\n\nUser-agent: dmr-codeplug-generator\nUser-agent: other\nDisallow: /private/\n"
        val rules = RobotsTxt.parse(text, "dmr-codeplug-generator")

        rules.allows("/home/repeaters/") shouldBe true
        rules.allows("/private/page") shouldBe false
        RobotsTxt.parse(text, "someone-else").allows("/home/") shouldBe false
    }

    @Test
    fun `the longest rule decides and allow wins a tie`() {
        val rules = RobotsTxt.parse("User-agent: *\nDisallow: /home/\nAllow: /home/repeaters/\nDisallow: /home/repeaters/*.pdf$\n", "dmr-codeplug-generator")

        rules.allows("/home/about/") shouldBe false
        rules.allows("/home/repeaters/vermont-repeaters/x/") shouldBe true
        rules.allows("/home/repeaters/plan.pdf") shouldBe false
        RobotsTxt.parse("User-agent: *\nDisallow: /a\nAllow: /a\n", "x").allows("/a") shouldBe true
    }

    @Test
    fun `comments, content signals and an empty disallow allow everything`() {
        val rules = RobotsTxt.parse("# signals\nContent-Signal: search=yes\nUser-agent: *\nDisallow:\n", "dmr-codeplug-generator")

        rules.allows("/home/repeaters/") shouldBe true
        RobotsTxt.NONE.allows("/anything") shouldBe true
    }
}
