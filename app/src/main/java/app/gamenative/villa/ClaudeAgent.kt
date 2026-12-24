package app.gamenative.villa

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.core.jsonMapper
import com.anthropic.helpers.BetaMessageAccumulator
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaFallbacksParam
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.BetaMessageParam
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTool
import com.anthropic.models.beta.messages.BetaToolResultBlockParam
import com.anthropic.models.beta.messages.BetaUsage
import com.anthropic.models.beta.messages.MessageCreateParams
import org.json.JSONObject
import java.time.Duration

/** Il dialogo con Claude: manda la storia, esegue gli strumenti richiesti, si ferma alla risposta o alla proposta. */
class ClaudeAgent(private val client: AnthropicClient, private val tools: AgentTools) {

    class Reply(val text: String, val suggestion: JSONObject?, val dollars: Double)

    class BudgetReached(val dollars: Double) : Exception()

    class Refused : Exception()

    /**
     * [history] cresce e basta: i blocchi di ragionamento valgono solo se la storia già inviata resta identica.
     * [onAppend] la salva a ogni passo, così un'interruzione non perde il lavoro.
     */
    fun reply(
        history: MutableList<BetaMessageParam>,
        onAppend: (BetaMessageParam) -> Unit,
        onStep: (String) -> Unit,
        isCancelled: () -> Boolean,
    ): Reply {
        var dollars = 0.0
        while (true) {
            if (isCancelled()) throw InterruptedException("cancelled")
            if (dollars > MAX_DOLLARS) throw BudgetReached(dollars)
            val message = send(history)
            dollars += price(message.usage())
            val stop = message.stopReason().orElse(null)
            if (stop == BetaStopReason.REFUSAL) throw Refused()
            fun append(param: BetaMessageParam) {
                history += param
                onAppend(param)
            }
            append(message.toParam())

            val text = message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("\n").trim()
            if (stop == BetaStopReason.PAUSE_TURN) continue
            if (stop != BetaStopReason.TOOL_USE) return Reply(text, null, dollars)

            var proposal: JSONObject? = null
            val results = message.content().mapNotNull { it.toolUse().orElse(null) }.map { call ->
                val input = JSONObject(jsonMapper().writeValueAsString(call._input()))
                onStep(tools.describe(call.name(), input))
                val result = if (proposal != null) ToolResult("ignored: a proposal was already made", true) else tools.run(call.name(), input)
                result.proposal?.let { proposal = it }
                BetaContentBlockParam.ofToolResult(
                    BetaToolResultBlockParam.builder().toolUseId(call.id()).content(result.text).isError(result.isError).build(),
                )
            }
            append(BetaMessageParam.ofUserOfContentBlockParams(results))
            proposal?.let { return Reply(it.optString("text"), it.optJSONObject("suggestion"), dollars) }
        }
    }

    private fun send(history: List<BetaMessageParam>): BetaMessage {
        val params = MessageCreateParams.builder()
            .model(MODEL)
            .maxTokens(32_000L)
            .addBeta("server-side-fallback-2026-07-01")
            .fallbacks(BetaFallbacksParam.ofDefault())
            .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.HIGH).build())
            .cacheControl(BetaCacheControlEphemeral.builder().build())
            .system(AgentPrompt.SYSTEM)
            .messages(history)
        tools.specs.forEach { params.addTool(toolOf(it)) }
        val accumulator = BetaMessageAccumulator.create()
        client.beta().messages().createStreaming(params.build()).use { response ->
            response.stream().forEach { accumulator.accumulate(it) }
        }
        return accumulator.message()
    }

    private fun toolOf(spec: ToolSpec): BetaTool {
        val properties = BetaTool.InputSchema.Properties.builder()
        spec.properties.forEach { (name, schema) -> properties.putAdditionalProperty(name, JsonValue.from(schema)) }
        return BetaTool.builder()
            .name(spec.name)
            .description(spec.description)
            .inputSchema(BetaTool.InputSchema.builder().properties(properties.build()).required(spec.required).build())
            .build()
    }

    companion object {
        const val MODEL = "claude-opus-5-6"
        const val MAX_DOLLARS = 5.0

        fun client(apiKey: String): AnthropicClient =
            AnthropicOkHttpClient.builder().apiKey(apiKey).timeout(Duration.ofMinutes(10)).build()

        /** Prezzi di listino di Claude Opus 5.6 per milione di token, dicembre 2026. */
        fun price(usage: BetaUsage): Double =
            (
                usage.inputTokens() * 4.0 +
                    usage.cacheCreationInputTokens().orElse(0L) * 5.0 +
                    usage.cacheReadInputTokens().orElse(0L) * 0.2 +
                    usage.outputTokens() * 20.0
                ) / 1_000_000
    }
}
