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

import io.brulejr.account.Account
import io.brulejr.plugin.ParameterResult
import io.brulejr.plugin.PluginService
import io.brulejr.pluginapi.candidate.Candidate
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.target.DeviceLimits
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.transform.TransformContext
import io.brulejr.recipe.CodeplugEdits
import io.brulejr.recipe.Recipe
import io.brulejr.recipe.RecipeService
import io.brulejr.recipe.RecipeTarget

/**
 * The first steps of a generation (PLAN.md §5.1): select from the viewer's pool, expand
 * (ADR-0013), run the recipe's transform chain with [DeviceProfile] as the transforms' device,
 * and replay the recipe's common codeplug edits (ADR-0045). [fit] then fits it to one of the
 * recipe's radios with that radio's edits. A generation writes what this makes; the preview shows it
 * (ADR-0032).
 */
class CodeplugBuilder(
    private val recipeService: RecipeService,
    private val pluginService: PluginService,
) {

    /**
     * @param onStep told as each step starts: `select`, `expand` (with the repeater count) or `transform`
     *   (which covers the common edits too)
     * @throws IllegalStateException when a transform of the chain is not loaded or has bad settings
     */
    fun build(
        viewer: Account,
        recipe: Recipe,
        settings: RadioSettings,
        profile: DeviceProfile,
        target: String? = null,
        onStep: (step: String, repeaters: Int) -> Unit = { _, _ -> },
    ): BuiltCodeplug {
        val entries = mutableListOf<ReportEntry>()
        onStep("select", 0)
        val selection = recipeService.select(viewer, recipe)
        entries += selection.report

        onStep("expand", selection.candidates.repeaters.size)
        val expansion = Expander(recipe.name, settings, recipe.spec.power(), recipe.spec.bandwidth()).expand(selection.candidates)
        entries += expansion.report

        val expandedEntries = entries.toList()
        onStep("transform", selection.candidates.repeaters.size)
        val transformed = transform(expansion.ir, recipe, profile, target, entries) { selection.candidates.candidate(it) }
        val (edited, editEntries) = CodeplugEditor(CodeplugEditor.stage(CodeplugEdits.COMMON))
            .apply(transformed, recipeService.codeplugEdits(recipe, CodeplugEdits.COMMON))
        entries += editEntries
        return BuiltCodeplug(selection, edited, entries.toList(), expansion.ir, expandedEntries, transformed)
    }

    /**
     * [built] fitted to the recipe's [target], whose device profile is [profile]: fit, the target's
     * radio layer of edits, then the fit again (ADR-0045).
     */
    fun fit(built: BuiltCodeplug, recipe: Recipe, target: RecipeTarget, profile: DeviceProfile): FittedCodeplug =
        fit(built.ir, profile, target.value, recipeService.codeplugEdits(recipe, target.value), settingSpecs(target, profile))

    /** The radio-only settings [target]'s plugin offers for [profile] (ADR-0047). */
    fun settingSpecs(target: RecipeTarget, profile: DeviceProfile): List<ParameterSpec> =
        recipeService.resolve(target).first.channelSettings(profile)

    private fun transform(
        input: CodeplugIR,
        recipe: Recipe,
        profile: DeviceProfile,
        runsFor: String?,
        entries: MutableList<ReportEntry>,
        candidate: (String) -> Candidate?,
    ): CodeplugIR = recipe.spec.transforms.fold(input) { ir, step ->
        val plugin = pluginService.transforms().firstOrNull { it.descriptor.id == step.pluginId }
            ?: throw IllegalStateException("the transform ${step.pluginId} is not loaded")
        pluginService.requireEnabled(step.pluginId)
        val params = when (val parsed = pluginService.parseParameters(step.pluginId, step.params)) {
            is ParameterResult.Valid -> parsed.values
            is ParameterResult.Invalid ->
                throw IllegalStateException("the transform ${step.pluginId} has bad settings: ${parsed.errors.joinToString { "${it.key} ${it.message}" }}")
        }
        plugin.apply(
            ir,
            params,
            object : TransformContext {
                override val deviceProfile = profile
                override val report = ReportSink { entries += it }
                override val target = runsFor
                override fun candidate(id: String) = candidate(id)
            },
        )
    }

    companion object {
        /**
         * [ir] fitted to [profile] with the radio layer [layer]'s [edits] between two fits, then the
         * layer's radio-only settings resolved over the result with the target's [specs] (ADR-0047).
         * Without edits the second fit is left out: it would change nothing.
         */
        fun fit(
            ir: CodeplugIR,
            profile: DeviceProfile,
            layer: String,
            edits: CodeplugEdits,
            specs: List<ParameterSpec> = emptyList(),
        ): FittedCodeplug {
            val fitted = DeviceFitter(profile).fit(ir)
            val resolver = ChannelSettingsResolver(specs, CodeplugEditor.stage(layer))
            if (edits.isEmpty()) {
                val settings = resolver.resolve(fitted.ir, edits)
                return FittedCodeplug(fitted.ir, fitted.ir, fitted.ir, fitted.report + settings.entries, settings)
            }
            val (edited, editEntries) = CodeplugEditor(CodeplugEditor.stage(layer)).apply(fitted.ir, edits)
            val again = DeviceFitter(profile).fit(edited)
            val settings = resolver.resolve(again.ir, edits)
            return FittedCodeplug(fitted.ir, edited, again.ir, fitted.report + editEntries + again.report + settings.entries, settings)
        }

        /** The preview's radio settings: expansion needs some, and the preview never shows or writes them. */
        val PREVIEW_SETTINGS = RadioSettings(callsign = "PREVIEW", dmrId = 1)

        /** The transforms' device in the preview: a radio without limits, so nothing is fitted (ADR-0032). */
        val NO_RADIO = DeviceProfile(id = "none", name = "No radio", limits = DeviceLimits.NONE)
    }
}
