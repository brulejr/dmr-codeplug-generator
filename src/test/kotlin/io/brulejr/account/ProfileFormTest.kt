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

package io.brulejr.account

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import jakarta.validation.Validation
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class ProfileFormTest {

    private val validator = Validation.buildDefaultValidatorFactory().validator

    private fun invalid(form: ProfileForm) = validator.validate(form).map { it.propertyPath.toString() }

    @ParameterizedTest
    @ValueSource(strings = ["", "N0CALL", "n0call", "VA0ZZZ", "2E0ZZZ", "K0Z"])
    fun `accepts callsigns`(callsign: String) {
        invalid(ProfileForm(callsign = callsign)).shouldBeEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["NOCALL", "K1", "N0CALL/P", "TOOLONG123", "n0 call"])
    fun `rejects other callsigns`(callsign: String) {
        invalid(ProfileForm(callsign = callsign)) shouldContainExactly listOf("callsign")
    }

    @ParameterizedTest
    @ValueSource(ints = [0, -1, 16_777_216])
    fun `rejects DMR IDs outside 24 bits`(dmrId: Int) {
        invalid(ProfileForm(dmrId = dmrId)) shouldContainExactly listOf("dmrId")
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 3123456, 16_777_215])
    fun `accepts DMR IDs in range`(dmrId: Int) {
        invalid(ProfileForm(dmrId = dmrId)).shouldBeEmpty()
    }
}
