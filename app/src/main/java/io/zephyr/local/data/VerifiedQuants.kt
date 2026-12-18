package io.zephyr.local.data

import kotlinx.serialization.Serializable

/**
 * Quantisation files verified against the Hugging Face API (blobs=true).
 * Only files that really exist in the model repository are listed here,
 * together with their exact byte size and GGUF filename. The UI never offers
 * a quant that is missing from this table.
 */
@Serializable
data class VerifiedQuant(
    val label: String,
    val file: String,
    val sizeBytes: Long
)

object VerifiedQuants {

    private val map: Map<String, List<VerifiedQuant>> = mapOf(
        "qwen25-0.5b" to listOf(
            VerifiedQuant("Q2_K", "Qwen2.5-0.5B-Instruct-Q2_K.gguf", 338607520L),
            VerifiedQuant("Q3_K_M", "Qwen2.5-0.5B-Instruct-Q3_K_M.gguf", 355466656L),
            VerifiedQuant("Q4_K_S", "Qwen2.5-0.5B-Instruct-Q4_K_S.gguf", 385472064L),
            VerifiedQuant("Q4_K_M", "Qwen2.5-0.5B-Instruct-Q4_K_M.gguf", 397808192L),
            VerifiedQuant("Q5_K_M", "Qwen2.5-0.5B-Instruct-Q5_K_M.gguf", 420086336L),
            VerifiedQuant("Q6_K", "Qwen2.5-0.5B-Instruct-Q6_K.gguf", 505736768L),
            VerifiedQuant("Q8_0", "Qwen2.5-0.5B-Instruct-Q8_0.gguf", 531068480L)
        ),
        "qwen25-1.5b" to listOf(
            VerifiedQuant("Q2_K", "Qwen2.5-1.5B-Instruct-Q2_K.gguf", 676304992L),
            VerifiedQuant("Q3_K_M", "Qwen2.5-1.5B-Instruct-Q3_K_M.gguf", 824178784L),
            VerifiedQuant("Q4_K_S", "Qwen2.5-1.5B-Instruct-Q4_K_S.gguf", 940312832L),
            VerifiedQuant("Q4_K_M", "Qwen2.5-1.5B-Instruct-Q4_K_M.gguf", 986048768L),
            VerifiedQuant("Q5_K_M", "Qwen2.5-1.5B-Instruct-Q5_K_M.gguf", 1125050624L),
            VerifiedQuant("Q6_K", "Qwen2.5-1.5B-Instruct-Q6_K.gguf", 1272740096L),
            VerifiedQuant("Q8_0", "Qwen2.5-1.5B-Instruct-Q8_0.gguf", 1646573312L)
        ),
        "qwen25-3b" to listOf(
            VerifiedQuant("Q2_K", "Qwen2.5-3B-Instruct-Q2_K.gguf", 1274756256L),
            VerifiedQuant("Q3_K_M", "Qwen2.5-3B-Instruct-Q3_K_M.gguf", 1590475936L),
            VerifiedQuant("Q4_K_S", "Qwen2.5-3B-Instruct-Q4_K_S.gguf", 1834384544L),
            VerifiedQuant("Q4_K_M", "Qwen2.5-3B-Instruct-Q4_K_M.gguf", 1929903264L),
            VerifiedQuant("Q5_K_M", "Qwen2.5-3B-Instruct-Q5_K_M.gguf", 2224815264L),
            VerifiedQuant("Q6_K", "Qwen2.5-3B-Instruct-Q6_K.gguf", 2538159264L),
            VerifiedQuant("Q8_0", "Qwen2.5-3B-Instruct-Q8_0.gguf", 3285476512L)
        ),
        "qwen25-7b" to listOf(
            VerifiedQuant("Q2_K", "Qwen2.5-7B-Instruct-Q2_K.gguf", 3015940800L),
            VerifiedQuant("Q3_K_M", "Qwen2.5-7B-Instruct-Q3_K_M.gguf", 3808391872L),
            VerifiedQuant("Q4_K_S", "Qwen2.5-7B-Instruct-Q4_K_S.gguf", 4457769664L),
            VerifiedQuant("Q4_K_M", "Qwen2.5-7B-Instruct-Q4_K_M.gguf", 4683074240L),
            VerifiedQuant("Q5_K_M", "Qwen2.5-7B-Instruct-Q5_K_M.gguf", 5444831936L),
            VerifiedQuant("Q6_K", "Qwen2.5-7B-Instruct-Q6_K.gguf", 6254199488L),
            VerifiedQuant("Q8_0", "Qwen2.5-7B-Instruct-Q8_0.gguf", 8098525888L)
        ),
        "qwen25-coder-1.5b" to listOf(
            VerifiedQuant("Q2_K", "Qwen2.5-Coder-1.5B-Instruct-Q2_K.gguf", 676305184L),
            VerifiedQuant("Q3_K_M", "Qwen2.5-Coder-1.5B-Instruct-Q3_K_M.gguf", 824178976L),
            VerifiedQuant("Q4_K_S", "Qwen2.5-Coder-1.5B-Instruct-Q4_K_S.gguf", 940312864L),
            VerifiedQuant("Q4_K_M", "Qwen2.5-Coder-1.5B-Instruct-Q4_K_M.gguf", 986048800L),
            VerifiedQuant("Q5_K_M", "Qwen2.5-Coder-1.5B-Instruct-Q5_K_M.gguf", 1125050656L),
            VerifiedQuant("Q6_K", "Qwen2.5-Coder-1.5B-Instruct-Q6_K.gguf", 1272740128L),
            VerifiedQuant("Q8_0", "Qwen2.5-Coder-1.5B-Instruct-Q8_0.gguf", 1646573344L)
        ),
        "qwen25-coder-3b" to listOf(
            VerifiedQuant("Q2_K", "Qwen2.5-Coder-3B-Instruct-Q2_K.gguf", 1274756352L),
            VerifiedQuant("Q3_K_M", "Qwen2.5-Coder-3B-Instruct-Q3_K_M.gguf", 1590476032L),
            VerifiedQuant("Q4_K_S", "Qwen2.5-Coder-3B-Instruct-Q4_K_S.gguf", 1834384640L),
            VerifiedQuant("Q4_K_M", "Qwen2.5-Coder-3B-Instruct-Q4_K_M.gguf", 1929903360L),
            VerifiedQuant("Q5_K_M", "Qwen2.5-Coder-3B-Instruct-Q5_K_M.gguf", 2224815360L),
            VerifiedQuant("Q6_K", "Qwen2.5-Coder-3B-Instruct-Q6_K.gguf", 2538159360L),
            VerifiedQuant("Q8_0", "Qwen2.5-Coder-3B-Instruct-Q8_0.gguf", 3285476608L)
        ),
        "qwen25-coder-7b" to listOf(
            VerifiedQuant("Q2_K", "Qwen2.5-Coder-7B-Instruct-Q2_K.gguf", 3015940896L),
            VerifiedQuant("Q3_K_M", "Qwen2.5-Coder-7B-Instruct-Q3_K_M.gguf", 3808391968L),
            VerifiedQuant("Q4_K_S", "Qwen2.5-Coder-7B-Instruct-Q4_K_S.gguf", 4457769760L),
            VerifiedQuant("Q4_K_M", "Qwen2.5-Coder-7B-Instruct-Q4_K_M.gguf", 4683074336L),
            VerifiedQuant("Q5_K_M", "Qwen2.5-Coder-7B-Instruct-Q5_K_M.gguf", 5444832032L),
            VerifiedQuant("Q6_K", "Qwen2.5-Coder-7B-Instruct-Q6_K.gguf", 6254199584L),
            VerifiedQuant("Q8_0", "Qwen2.5-Coder-7B-Instruct-Q8_0.gguf", 8098525984L)
        ),
        "llama32-1b" to listOf(
            VerifiedQuant("Q4_K_S", "Llama-3.2-1B-Instruct-Q4_K_S.gguf", 775647360L),
            VerifiedQuant("Q4_K_M", "Llama-3.2-1B-Instruct-Q4_K_M.gguf", 807694464L),
            VerifiedQuant("Q5_K_M", "Llama-3.2-1B-Instruct-Q5_K_M.gguf", 911503488L),
            VerifiedQuant("Q6_K", "Llama-3.2-1B-Instruct-Q6_K.gguf", 1021800576L),
            VerifiedQuant("Q8_0", "Llama-3.2-1B-Instruct-Q8_0.gguf", 1321083008L)
        ),
        "llama32-3b" to listOf(
            VerifiedQuant("Q4_K_S", "Llama-3.2-3B-Instruct-Q4_K_S.gguf", 1928200736L),
            VerifiedQuant("Q4_K_M", "Llama-3.2-3B-Instruct-Q4_K_M.gguf", 2019377696L),
            VerifiedQuant("Q5_K_M", "Llama-3.2-3B-Instruct-Q5_K_M.gguf", 2322154016L),
            VerifiedQuant("Q6_K", "Llama-3.2-3B-Instruct-Q6_K.gguf", 2643853856L),
            VerifiedQuant("Q8_0", "Llama-3.2-3B-Instruct-Q8_0.gguf", 3421899296L)
        ),
        "phi35-mini" to listOf(
            VerifiedQuant("Q2_K", "Phi-3.5-mini-instruct-Q2_K.gguf", 1416204576L),
            VerifiedQuant("Q3_K_M", "Phi-3.5-mini-instruct-Q3_K_M.gguf", 1955477280L),
            VerifiedQuant("Q4_K_S", "Phi-3.5-mini-instruct-Q4_K_S.gguf", 2188760352L),
            VerifiedQuant("Q4_K_M", "Phi-3.5-mini-instruct-Q4_K_M.gguf", 2393232672L),
            VerifiedQuant("Q5_K_M", "Phi-3.5-mini-instruct-Q5_K_M.gguf", 2815276320L),
            VerifiedQuant("Q6_K", "Phi-3.5-mini-instruct-Q6_K.gguf", 3135853344L),
            VerifiedQuant("Q8_0", "Phi-3.5-mini-instruct-Q8_0.gguf", 4061222688L)
        ),
        "deepseek-r1-1.5b" to listOf(
            VerifiedQuant("Q2_K", "DeepSeek-R1-Distill-Qwen-1.5B-Q2_K.gguf", 752880224L),
            VerifiedQuant("Q3_K_M", "DeepSeek-R1-Distill-Qwen-1.5B-Q3_K_M.gguf", 924456032L),
            VerifiedQuant("Q4_K_S", "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_S.gguf", 1071584864L),
            VerifiedQuant("Q4_K_M", "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf", 1117320800L),
            VerifiedQuant("Q5_K_M", "DeepSeek-R1-Distill-Qwen-1.5B-Q5_K_M.gguf", 1285494368L),
            VerifiedQuant("Q6_K", "DeepSeek-R1-Distill-Qwen-1.5B-Q6_K.gguf", 1464178784L),
            VerifiedQuant("Q8_0", "DeepSeek-R1-Distill-Qwen-1.5B-Q8_0.gguf", 1894532192L)
        ),
        "deepseek-r1-7b" to listOf(
            VerifiedQuant("Q2_K", "DeepSeek-R1-Distill-Qwen-7B-Q2_K.gguf", 3015940064L),
            VerifiedQuant("Q3_K_M", "DeepSeek-R1-Distill-Qwen-7B-Q3_K_M.gguf", 3808391136L),
            VerifiedQuant("Q4_K_S", "DeepSeek-R1-Distill-Qwen-7B-Q4_K_S.gguf", 4457768928L),
            VerifiedQuant("Q4_K_M", "DeepSeek-R1-Distill-Qwen-7B-Q4_K_M.gguf", 4683073504L),
            VerifiedQuant("Q5_K_M", "DeepSeek-R1-Distill-Qwen-7B-Q5_K_M.gguf", 5444831200L),
            VerifiedQuant("Q6_K", "DeepSeek-R1-Distill-Qwen-7B-Q6_K.gguf", 6254198752L),
            VerifiedQuant("Q8_0", "DeepSeek-R1-Distill-Qwen-7B-Q8_0.gguf", 8098525152L)
        ),
        "deepseek-r1-8b" to listOf(
            VerifiedQuant("Q2_K", "DeepSeek-R1-Distill-Llama-8B-Q2_K.gguf", 3179133792L),
            VerifiedQuant("Q3_K_M", "DeepSeek-R1-Distill-Llama-8B-Q3_K_M.gguf", 4018920288L),
            VerifiedQuant("Q4_K_S", "DeepSeek-R1-Distill-Llama-8B-Q4_K_S.gguf", 4692671328L),
            VerifiedQuant("Q4_K_M", "DeepSeek-R1-Distill-Llama-8B-Q4_K_M.gguf", 4920736608L),
            VerifiedQuant("Q5_K_M", "DeepSeek-R1-Distill-Llama-8B-Q5_K_M.gguf", 5732989792L),
            VerifiedQuant("Q6_K", "DeepSeek-R1-Distill-Llama-8B-Q6_K.gguf", 6596008800L),
            VerifiedQuant("Q8_0", "DeepSeek-R1-Distill-Llama-8B-Q8_0.gguf", 8540773216L)
        ),
        "gemma2-2b" to listOf(
            VerifiedQuant("Q4_K_S", "gemma-2-2b-it-Q4_K_S.gguf", 1638651744L),
            VerifiedQuant("Q4_K_M", "gemma-2-2b-it-Q4_K_M.gguf", 1708582752L),
            VerifiedQuant("Q5_K_M", "gemma-2-2b-it-Q5_K_M.gguf", 1923278688L),
            VerifiedQuant("Q6_K", "gemma-2-2b-it-Q6_K.gguf", 2151393120L),
            VerifiedQuant("Q8_0", "gemma-2-2b-it-Q8_0.gguf", 2784495456L)
        ),
        "gemma2-9b" to listOf(
            VerifiedQuant("Q2_K", "gemma-2-9b-it-Q2_K.gguf", 3805397952L),
            VerifiedQuant("Q3_K_M", "gemma-2-9b-it-Q3_K_M.gguf", 4761781184L),
            VerifiedQuant("Q4_K_S", "gemma-2-9b-it-Q4_K_S.gguf", 5478925248L),
            VerifiedQuant("Q4_K_M", "gemma-2-9b-it-Q4_K_M.gguf", 5761057728L),
            VerifiedQuant("Q5_K_M", "gemma-2-9b-it-Q5_K_M.gguf", 6647366592L),
            VerifiedQuant("Q6_K", "gemma-2-9b-it-Q6_K.gguf", 7589069760L),
            VerifiedQuant("Q8_0", "gemma-2-9b-it-Q8_0.gguf", 9827148736L)
        ),
        "mistral-7b" to listOf(
            VerifiedQuant("Q2_K", "Mistral-7B-Instruct-v0.3-Q2_K.gguf", 2722877664L),
            VerifiedQuant("Q3_K_M", "Mistral-7B-Instruct-v0.3-Q3_K_M.gguf", 3522941152L),
            VerifiedQuant("Q4_K_S", "Mistral-7B-Instruct-v0.3-Q4_K_S.gguf", 4144746720L),
            VerifiedQuant("Q4_K_M", "Mistral-7B-Instruct-v0.3-Q4_K_M.gguf", 4372812000L),
            VerifiedQuant("Q5_K_M", "Mistral-7B-Instruct-v0.3-Q5_K_M.gguf", 5136175328L),
            VerifiedQuant("Q6_K", "Mistral-7B-Instruct-v0.3-Q6_K.gguf", 5947248864L),
            VerifiedQuant("Q8_0", "Mistral-7B-Instruct-v0.3-Q8_0.gguf", 7702565088L)
        ),
        "smollm2-1.7b" to listOf(
            VerifiedQuant("Q2_K", "SmolLM2-1.7B-Instruct-Q2_K.gguf", 674583520L),
            VerifiedQuant("Q3_K_M", "SmolLM2-1.7B-Instruct-Q3_K_M.gguf", 860181472L),
            VerifiedQuant("Q4_K_S", "SmolLM2-1.7B-Instruct-Q4_K_S.gguf", 999117792L),
            VerifiedQuant("Q4_K_M", "SmolLM2-1.7B-Instruct-Q4_K_M.gguf", 1055609824L),
            VerifiedQuant("Q5_K_M", "SmolLM2-1.7B-Instruct-Q5_K_M.gguf", 1225479136L),
            VerifiedQuant("Q6_K", "SmolLM2-1.7B-Instruct-Q6_K.gguf", 1405965280L),
            VerifiedQuant("Q8_0", "SmolLM2-1.7B-Instruct-Q8_0.gguf", 1820414944L)
        ),
        "hermes3-8b" to listOf(
            VerifiedQuant("Q2_K", "Hermes-3-Llama-3.1-8B-Q2_K.gguf", 3179131808L),
            VerifiedQuant("Q3_K_M", "Hermes-3-Llama-3.1-8B-Q3_K_M.gguf", 4018918304L),
            VerifiedQuant("Q4_K_S", "Hermes-3-Llama-3.1-8B-Q4_K_S.gguf", 4692669344L),
            VerifiedQuant("Q4_K_M", "Hermes-3-Llama-3.1-8B-Q4_K_M.gguf", 4920734624L),
            VerifiedQuant("Q5_K_M", "Hermes-3-Llama-3.1-8B-Q5_K_M.gguf", 5732987808L),
            VerifiedQuant("Q6_K", "Hermes-3-Llama-3.1-8B-Q6_K.gguf", 6596006816L),
            VerifiedQuant("Q8_0", "Hermes-3-Llama-3.1-8B-Q8_0.gguf", 8540771232L)
        ),
        "granite31-2b" to listOf(
            VerifiedQuant("Q2_K", "granite-3.1-2b-instruct-Q2_K.gguf", 978245184L),
            VerifiedQuant("Q3_K_M", "granite-3.1-2b-instruct-Q3_K_M.gguf", 1251726912L),
            VerifiedQuant("Q4_K_S", "granite-3.1-2b-instruct-Q4_K_S.gguf", 1464391232L),
            VerifiedQuant("Q4_K_M", "granite-3.1-2b-instruct-Q4_K_M.gguf", 1545295424L),
            VerifiedQuant("Q5_K_M", "granite-3.1-2b-instruct-Q5_K_M.gguf", 1804817984L),
            VerifiedQuant("Q6_K", "granite-3.1-2b-instruct-Q6_K.gguf", 2080560704L),
            VerifiedQuant("Q8_0", "granite-3.1-2b-instruct-Q8_0.gguf", 2694110208L)
        ),
        "tinyllama-1.1b" to listOf(
            VerifiedQuant("Q2_K", "tinyllama-1.1b-chat-v1.0.Q2_K.gguf", 483116416L),
            VerifiedQuant("Q3_K_M", "tinyllama-1.1b-chat-v1.0.Q3_K_M.gguf", 550819200L),
            VerifiedQuant("Q4_K_S", "tinyllama-1.1b-chat-v1.0.Q4_K_S.gguf", 643728768L),
            VerifiedQuant("Q4_K_M", "tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf", 668788096L),
            VerifiedQuant("Q5_K_M", "tinyllama-1.1b-chat-v1.0.Q5_K_M.gguf", 783017344L),
            VerifiedQuant("Q6_K", "tinyllama-1.1b-chat-v1.0.Q6_K.gguf", 904385920L),
            VerifiedQuant("Q8_0", "tinyllama-1.1b-chat-v1.0.Q8_0.gguf", 1170781568L)
        ),
        "qwen25-14b" to listOf(
            VerifiedQuant("Q2_K", "Qwen2.5-14B-Instruct-Q2_K.gguf", 5770498176L),
            VerifiedQuant("Q3_K_M", "Qwen2.5-14B-Instruct-Q3_K_M.gguf", 7339204736L),
            VerifiedQuant("Q4_K_S", "Qwen2.5-14B-Instruct-Q4_K_S.gguf", 8573431936L),
            VerifiedQuant("Q4_K_M", "Qwen2.5-14B-Instruct-Q4_K_M.gguf", 8988110976L),
            VerifiedQuant("Q5_K_M", "Qwen2.5-14B-Instruct-Q5_K_M.gguf", 10508873856L),
            VerifiedQuant("Q6_K", "Qwen2.5-14B-Instruct-Q6_K.gguf", 12124684416L),
            VerifiedQuant("Q8_0", "Qwen2.5-14B-Instruct-Q8_0.gguf", 15701598336L)
        ),
        "qwen25-coder-14b" to listOf(
            VerifiedQuant("Q2_K", "Qwen2.5-Coder-14B-Instruct-Q2_K.gguf", 5770498272L),
            VerifiedQuant("Q3_K_M", "Qwen2.5-Coder-14B-Instruct-Q3_K_M.gguf", 7339204832L),
            VerifiedQuant("Q4_K_S", "Qwen2.5-Coder-14B-Instruct-Q4_K_S.gguf", 8573432032L),
            VerifiedQuant("Q4_K_M", "Qwen2.5-Coder-14B-Instruct-Q4_K_M.gguf", 8988111072L),
            VerifiedQuant("Q5_K_M", "Qwen2.5-Coder-14B-Instruct-Q5_K_M.gguf", 10508873952L),
            VerifiedQuant("Q6_K", "Qwen2.5-Coder-14B-Instruct-Q6_K.gguf", 12124684512L),
            VerifiedQuant("Q8_0", "Qwen2.5-Coder-14B-Instruct-Q8_0.gguf", 15701598432L)
        ),
        "deepseek-r1-14b" to listOf(
            VerifiedQuant("Q2_K", "DeepSeek-R1-Distill-Qwen-14B-Q2_K.gguf", 5770497440L),
            VerifiedQuant("Q3_K_M", "DeepSeek-R1-Distill-Qwen-14B-Q3_K_M.gguf", 7339204000L),
            VerifiedQuant("Q4_K_S", "DeepSeek-R1-Distill-Qwen-14B-Q4_K_S.gguf", 8573431200L),
            VerifiedQuant("Q4_K_M", "DeepSeek-R1-Distill-Qwen-14B-Q4_K_M.gguf", 8988110240L),
            VerifiedQuant("Q5_K_M", "DeepSeek-R1-Distill-Qwen-14B-Q5_K_M.gguf", 10508873120L),
            VerifiedQuant("Q6_K", "DeepSeek-R1-Distill-Qwen-14B-Q6_K.gguf", 12124683680L),
            VerifiedQuant("Q8_0", "DeepSeek-R1-Distill-Qwen-14B-Q8_0.gguf", 15701597600L)
        ),
        "phi3-mini-4k" to listOf(
            VerifiedQuant("Q2_K", "Phi-3-mini-4k-instruct-Q2_K.gguf", 1416203264L),
            VerifiedQuant("Q3_K_M", "Phi-3-mini-4k-instruct-Q3_K_M.gguf", 1955475968L),
            VerifiedQuant("Q4_K_S", "Phi-3-mini-4k-instruct-Q4_K_S.gguf", 2188759040L),
            VerifiedQuant("Q4_K_M", "Phi-3-mini-4k-instruct-Q4_K_M.gguf", 2393231360L),
            VerifiedQuant("Q5_K_M", "Phi-3-mini-4k-instruct-Q5_K_M.gguf", 2815275008L),
            VerifiedQuant("Q6_K", "Phi-3-mini-4k-instruct-Q6_K.gguf", 3135852032L),
            VerifiedQuant("Q8_0", "Phi-3-mini-4k-instruct-Q8_0.gguf", 4061221376L)
        ),
        "mistral-nemo-12b" to listOf(
            VerifiedQuant("Q2_K", "Mistral-Nemo-Instruct-2407-Q2_K.gguf", 4791051392L),
            VerifiedQuant("Q3_K_M", "Mistral-Nemo-Instruct-2407-Q3_K_M.gguf", 6083093632L),
            VerifiedQuant("Q4_K_S", "Mistral-Nemo-Instruct-2407-Q4_K_S.gguf", 7120200832L),
            VerifiedQuant("Q4_K_M", "Mistral-Nemo-Instruct-2407-Q4_K_M.gguf", 7477208192L),
            VerifiedQuant("Q5_K_M", "Mistral-Nemo-Instruct-2407-Q5_K_M.gguf", 8727635072L),
            VerifiedQuant("Q6_K", "Mistral-Nemo-Instruct-2407-Q6_K.gguf", 10056213632L),
            VerifiedQuant("Q8_0", "Mistral-Nemo-Instruct-2407-Q8_0.gguf", 13022372992L)
        ),
        "yi15-6b" to listOf(
            VerifiedQuant("Q2_K", "Yi-1.5-6B-Chat-Q2_K.gguf", 2337067104L),
            VerifiedQuant("Q3_K_M", "Yi-1.5-6B-Chat-Q3_K_M.gguf", 2992836704L),
            VerifiedQuant("Q4_K_S", "Yi-1.5-6B-Chat-Q4_K_S.gguf", 3502919776L),
            VerifiedQuant("Q4_K_M", "Yi-1.5-6B-Chat-Q4_K_M.gguf", 3673968736L),
            VerifiedQuant("Q5_K_M", "Yi-1.5-6B-Chat-Q5_K_M.gguf", 4304425056L),
            VerifiedQuant("Q6_K", "Yi-1.5-6B-Chat-Q6_K.gguf", 4974284896L),
            VerifiedQuant("Q8_0", "Yi-1.5-6B-Chat-Q8_0.gguf", 6442127456L)
        ),
        "llama3-8b" to listOf(
            VerifiedQuant("Q2_K", "Meta-Llama-3-8B-Instruct-Q2_K.gguf", 3179131456L),
            VerifiedQuant("Q3_K_M", "Meta-Llama-3-8B-Instruct-Q3_K_M.gguf", 4018917952L),
            VerifiedQuant("Q4_K_S", "Meta-Llama-3-8B-Instruct-Q4_K_S.gguf", 4692668992L),
            VerifiedQuant("Q4_K_M", "Meta-Llama-3-8B-Instruct-Q4_K_M.gguf", 4920734272L),
            VerifiedQuant("Q5_K_M", "Meta-Llama-3-8B-Instruct-Q5_K_M.gguf", 5732987456L),
            VerifiedQuant("Q6_K", "Meta-Llama-3-8B-Instruct-Q6_K.gguf", 6596006464L),
            VerifiedQuant("Q8_0", "Meta-Llama-3-8B-Instruct-Q8_0.gguf", 8540770880L)
        ),
        "codegemma-7b" to listOf(
            VerifiedQuant("Q2_K", "codegemma-7b-it-Q2_K.gguf", 3481447424L),
            VerifiedQuant("Q3_K_M", "codegemma-7b-it-Q3_K_M.gguf", 4369329152L),
            VerifiedQuant("Q4_K_S", "codegemma-7b-it-Q4_K_S.gguf", 5046447104L),
            VerifiedQuant("Q4_K_M", "codegemma-7b-it-Q4_K_M.gguf", 5329759232L),
            VerifiedQuant("Q5_K_M", "codegemma-7b-it-Q5_K_M.gguf", 6144502784L),
            VerifiedQuant("Q6_K", "codegemma-7b-it-Q6_K.gguf", 7010167808L),
            VerifiedQuant("Q8_0", "codegemma-7b-it-Q8_0.gguf", 9077844992L)
        ),
        "smollm2-360m" to listOf(
            VerifiedQuant("Q2_K", "SmolLM2-360M-Instruct-Q2_K.gguf", 218674080L),
            VerifiedQuant("Q3_K_M", "SmolLM2-360M-Instruct-Q3_K_M.gguf", 234686880L),
            VerifiedQuant("Q4_K_S", "SmolLM2-360M-Instruct-Q4_K_S.gguf", 259915680L),
            VerifiedQuant("Q4_K_M", "SmolLM2-360M-Instruct-Q4_K_M.gguf", 270590880L),
            VerifiedQuant("Q5_K_M", "SmolLM2-360M-Instruct-Q5_K_M.gguf", 289944480L),
            VerifiedQuant("Q6_K", "SmolLM2-360M-Instruct-Q6_K.gguf", 367358880L),
            VerifiedQuant("Q8_0", "SmolLM2-360M-Instruct-Q8_0.gguf", 386405280L)
        ),
        "qwen25-coder-0.5b" to listOf(
            VerifiedQuant("Q4_K_S", "Qwen2.5-Coder-0.5B-Instruct-Q4_K_S.gguf", 385472160L),
            VerifiedQuant("Q4_K_M", "Qwen2.5-Coder-0.5B-Instruct-Q4_K_M.gguf", 397808288L),
            VerifiedQuant("Q5_K_M", "Qwen2.5-Coder-0.5B-Instruct-Q5_K_M.gguf", 420086432L),
            VerifiedQuant("Q6_K", "Qwen2.5-Coder-0.5B-Instruct-Q6_K.gguf", 505736864L),
            VerifiedQuant("Q8_0", "Qwen2.5-Coder-0.5B-Instruct-Q8_0.gguf", 531068576L)
        ),
        "llama31-8b" to listOf(
            VerifiedQuant("Q2_K", "Meta-Llama-3.1-8B-Instruct-Q2_K.gguf", 3179136416L),
            VerifiedQuant("Q3_K_M", "Meta-Llama-3.1-8B-Instruct-Q3_K_M.gguf", 4018922912L),
            VerifiedQuant("Q4_K_S", "Meta-Llama-3.1-8B-Instruct-Q4_K_S.gguf", 4692673952L),
            VerifiedQuant("Q4_K_M", "Meta-Llama-3.1-8B-Instruct-Q4_K_M.gguf", 4920739232L),
            VerifiedQuant("Q5_K_M", "Meta-Llama-3.1-8B-Instruct-Q5_K_M.gguf", 5732992416L),
            VerifiedQuant("Q6_K", "Meta-Llama-3.1-8B-Instruct-Q6_K.gguf", 6596011424L),
            VerifiedQuant("Q8_0", "Meta-Llama-3.1-8B-Instruct-Q8_0.gguf", 8540775840L)
        ),
        "granite31-8b" to listOf(
            VerifiedQuant("Q2_K", "granite-3.1-8b-instruct-Q2_K.gguf", 3103590880L),
            VerifiedQuant("Q3_K_M", "granite-3.1-8b-instruct-Q3_K_M.gguf", 3996584416L),
            VerifiedQuant("Q4_K_S", "granite-3.1-8b-instruct-Q4_K_S.gguf", 4685760992L),
            VerifiedQuant("Q4_K_M", "granite-3.1-8b-instruct-Q4_K_M.gguf", 4942858720L),
            VerifiedQuant("Q5_K_M", "granite-3.1-8b-instruct-Q5_K_M.gguf", 5797448160L),
            VerifiedQuant("Q6_K", "granite-3.1-8b-instruct-Q6_K.gguf", 6705449440L),
            VerifiedQuant("Q8_0", "granite-3.1-8b-instruct-Q8_0.gguf", 8684246400L)
        ),
        "hermes3-3b" to listOf(
            VerifiedQuant("Q2_K", "Hermes-3-Llama-3.2-3B-Q2_K.gguf", 1363932256L),
            VerifiedQuant("Q3_K_M", "Hermes-3-Llama-3.2-3B-Q3_K_M.gguf", 1687155808L),
            VerifiedQuant("Q4_K_S", "Hermes-3-Llama-3.2-3B-Q4_K_S.gguf", 1928197216L),
            VerifiedQuant("Q4_K_M", "Hermes-3-Llama-3.2-3B-Q4_K_M.gguf", 2019374176L),
            VerifiedQuant("Q5_K_M", "Hermes-3-Llama-3.2-3B-Q5_K_M.gguf", 2322150496L),
            VerifiedQuant("Q6_K", "Hermes-3-Llama-3.2-3B-Q6_K.gguf", 2643850336L),
            VerifiedQuant("Q8_0", "Hermes-3-Llama-3.2-3B-Q8_0.gguf", 3421895776L)
        ),
        "gemma2-27b" to listOf(
            VerifiedQuant("Q2_K", "gemma-2-27b-it-Q2_K.gguf", 10449575424L),
            VerifiedQuant("Q3_K_M", "gemma-2-27b-it-Q3_K_M.gguf", 13424647680L),
            VerifiedQuant("Q4_K_S", "gemma-2-27b-it-Q4_K_S.gguf", 15739264512L),
            VerifiedQuant("Q4_K_M", "gemma-2-27b-it-Q4_K_M.gguf", 16645381632L),
            VerifiedQuant("Q5_K_M", "gemma-2-27b-it-Q5_K_M.gguf", 19408117248L),
            VerifiedQuant("Q6_K", "gemma-2-27b-it-Q6_K.gguf", 22343523840L),
            VerifiedQuant("Q8_0", "gemma-2-27b-it-Q8_0.gguf", 28937387520L)
        ),
        "yi15-9b" to listOf(
            VerifiedQuant("Q2_K", "Yi-1.5-9B-Chat-Q2_K.gguf", 3354325504L),
            VerifiedQuant("Q3_K_M", "Yi-1.5-9B-Chat-Q3_K_M.gguf", 4324405760L),
            VerifiedQuant("Q4_K_S", "Yi-1.5-9B-Chat-Q4_K_S.gguf", 5071860224L),
            VerifiedQuant("Q4_K_M", "Yi-1.5-9B-Chat-Q4_K_M.gguf", 5328957952L),
            VerifiedQuant("Q5_K_M", "Yi-1.5-9B-Chat-Q5_K_M.gguf", 6258258432L),
            VerifiedQuant("Q6_K", "Yi-1.5-9B-Chat-Q6_K.gguf", 7245640192L),
            VerifiedQuant("Q8_0", "Yi-1.5-9B-Chat-Q8_0.gguf", 9383916032L)
        ),
        "mistral-small-24b" to listOf(
            VerifiedQuant("Q2_K", "Mistral-Small-24B-Instruct-2501-Q2_K.gguf", 8890324672L),
            VerifiedQuant("Q3_K_M", "Mistral-Small-24B-Instruct-2501-Q3_K_M.gguf", 11474081472L),
            VerifiedQuant("Q4_K_S", "Mistral-Small-24B-Instruct-2501-Q4_K_S.gguf", 13549278912L),
            VerifiedQuant("Q4_K_M", "Mistral-Small-24B-Instruct-2501-Q4_K_M.gguf", 14333908672L),
            VerifiedQuant("Q5_K_M", "Mistral-Small-24B-Instruct-2501-Q5_K_M.gguf", 16763983552L),
            VerifiedQuant("Q6_K", "Mistral-Small-24B-Instruct-2501-Q6_K.gguf", 19345938112L),
            VerifiedQuant("Q8_0", "Mistral-Small-24B-Instruct-2501-Q8_0.gguf", 25054779072L)
        ),
        "qwen25-math-7b" to listOf(
            VerifiedQuant("Q2_K", "Qwen2.5-Math-7B-Instruct-Q2_K.gguf", 3015940832L),
            VerifiedQuant("Q3_K_M", "Qwen2.5-Math-7B-Instruct-Q3_K_M.gguf", 3808391904L),
            VerifiedQuant("Q4_K_S", "Qwen2.5-Math-7B-Instruct-Q4_K_S.gguf", 4457769696L),
            VerifiedQuant("Q4_K_M", "Qwen2.5-Math-7B-Instruct-Q4_K_M.gguf", 4683074272L),
            VerifiedQuant("Q5_K_M", "Qwen2.5-Math-7B-Instruct-Q5_K_M.gguf", 5444831968L),
            VerifiedQuant("Q6_K", "Qwen2.5-Math-7B-Instruct-Q6_K.gguf", 6254199520L),
            VerifiedQuant("Q8_0", "Qwen2.5-Math-7B-Instruct-Q8_0.gguf", 8098525920L)
        ),
        "internlm25-7b" to listOf(
            VerifiedQuant("Q2_K", "internlm2_5-7b-chat-Q2_K.gguf", 3005449344L),
            VerifiedQuant("Q3_K_M", "internlm2_5-7b-chat-Q3_K_M.gguf", 3830379648L),
            VerifiedQuant("Q4_K_S", "internlm2_5-7b-chat-Q4_K_S.gguf", 4484703360L),
            VerifiedQuant("Q4_K_M", "internlm2_5-7b-chat-Q4_K_M.gguf", 4712768640L),
            VerifiedQuant("Q5_K_M", "internlm2_5-7b-chat-Q5_K_M.gguf", 5506737280L),
            VerifiedQuant("Q6_K", "internlm2_5-7b-chat-Q6_K.gguf", 6350328960L),
            VerifiedQuant("Q8_0", "internlm2_5-7b-chat-Q8_0.gguf", 8224240768L)
        ),
        "codeqwen15-7b" to listOf(
            VerifiedQuant("Q2_K", "CodeQwen1.5-7B-Chat-Q2_K.gguf", 3052103424L),
            VerifiedQuant("Q3_K_M", "CodeQwen1.5-7B-Chat-Q3_K_M.gguf", 3808626432L),
            VerifiedQuant("Q4_K_S", "CodeQwen1.5-7B-Chat-Q4_K_S.gguf", 4414449408L),
            VerifiedQuant("Q4_K_M", "CodeQwen1.5-7B-Chat-Q4_K_M.gguf", 4738590464L),
            VerifiedQuant("Q5_K_M", "CodeQwen1.5-7B-Chat-Q5_K_M.gguf", 5428160256L),
            VerifiedQuant("Q6_K", "CodeQwen1.5-7B-Chat-Q6_K.gguf", 6377588480L),
            VerifiedQuant("Q8_0", "CodeQwen1.5-7B-Chat-Q8_0.gguf", 7706773248L)
        ),
        "nemotron-mini-4b" to listOf(
            VerifiedQuant("Q4_K_S", "Nemotron-Mini-4B-Instruct-Q4_K_S.gguf", 2583354432L),
            VerifiedQuant("Q4_K_M", "Nemotron-Mini-4B-Instruct-Q4_K_M.gguf", 2697387072L),
            VerifiedQuant("Q5_K_M", "Nemotron-Mini-4B-Instruct-Q5_K_M.gguf", 3059932224L),
            VerifiedQuant("Q6_K", "Nemotron-Mini-4B-Instruct-Q6_K.gguf", 3445136448L),
            VerifiedQuant("Q8_0", "Nemotron-Mini-4B-Instruct-Q8_0.gguf", 4459928640L)
        ),
        "ministral-8b" to listOf(
            VerifiedQuant("Q2_K", "Ministral-8B-Instruct-2410-Q2_K.gguf", 3185478464L),
            VerifiedQuant("Q3_K_M", "Ministral-8B-Instruct-2410-Q3_K_M.gguf", 4019227456L),
            VerifiedQuant("Q4_K_S", "Ministral-8B-Instruct-2410-Q4_K_S.gguf", 4685728576L),
            VerifiedQuant("Q4_K_M", "Ministral-8B-Instruct-2410-Q4_K_M.gguf", 4911500096L),
            VerifiedQuant("Q5_K_M", "Ministral-8B-Instruct-2410-Q5_K_M.gguf", 5724146496L),
            VerifiedQuant("Q6_K", "Ministral-8B-Instruct-2410-Q6_K.gguf", 6587583296L),
            VerifiedQuant("Q8_0", "Ministral-8B-Instruct-2410-Q8_0.gguf", 8529808192L)
        ),
        "qwen25-32b" to listOf(
            VerifiedQuant("Q2_K", "Qwen2.5-32B-Instruct-Q2_K.gguf", 12313099136L),
            VerifiedQuant("Q3_K_M", "Qwen2.5-32B-Instruct-Q3_K_M.gguf", 15935048576L),
            VerifiedQuant("Q4_K_S", "Qwen2.5-32B-Instruct-Q4_K_S.gguf", 18784410496L),
            VerifiedQuant("Q4_K_M", "Qwen2.5-32B-Instruct-Q4_K_M.gguf", 19851336576L),
            VerifiedQuant("Q5_K_M", "Qwen2.5-32B-Instruct-Q5_K_M.gguf", 23262157696L),
            VerifiedQuant("Q6_K", "Qwen2.5-32B-Instruct-Q6_K.gguf", 26886155136L),
            VerifiedQuant("Q8_0", "Qwen2.5-32B-Instruct-Q8_0.gguf", 34820885376L)
        ),
        "falcon3-7b" to listOf(
            VerifiedQuant("Q2_K", "Falcon3-7B-Instruct-Q2_K.gguf", 2886983104L),
            VerifiedQuant("Q3_K_M", "Falcon3-7B-Instruct-Q3_K_M.gguf", 3685850560L),
            VerifiedQuant("Q4_K_S", "Falcon3-7B-Instruct-Q4_K_S.gguf", 4331019712L),
            VerifiedQuant("Q4_K_M", "Falcon3-7B-Instruct-Q4_K_M.gguf", 4569726400L),
            VerifiedQuant("Q5_K_M", "Falcon3-7B-Instruct-Q5_K_M.gguf", 5321948608L),
            VerifiedQuant("Q6_K", "Falcon3-7B-Instruct-Q6_K.gguf", 6121184704L),
            VerifiedQuant("Q8_0", "Falcon3-7B-Instruct-Q8_0.gguf", 7926783424L)
        ),
        "olmo2-7b" to listOf(
            VerifiedQuant("Q2_K", "OLMo-2-1124-7B-Instruct-Q2_K.gguf", 2858262080L),
            VerifiedQuant("Q3_K_M", "OLMo-2-1124-7B-Instruct-Q3_K_M.gguf", 3651837504L),
            VerifiedQuant("Q4_K_S", "OLMo-2-1124-7B-Instruct-Q4_K_S.gguf", 4247756352L),
            VerifiedQuant("Q4_K_M", "OLMo-2-1124-7B-Instruct-Q4_K_M.gguf", 4472020544L),
            VerifiedQuant("Q5_K_M", "OLMo-2-1124-7B-Instruct-Q5_K_M.gguf", 5209169472L),
            VerifiedQuant("Q6_K", "OLMo-2-1124-7B-Instruct-Q6_K.gguf", 5992390208L),
            VerifiedQuant("Q8_0", "OLMo-2-1124-7B-Instruct-Q8_0.gguf", 7759896128L)
        ),
        "qwen25-1.5b-abliterated" to listOf(
            VerifiedQuant("Q2_K", "Qwen2.5-1.5B-Instruct-abliterated.Q2_K.gguf", 676305472L),
            VerifiedQuant("Q3_K_M", "Qwen2.5-1.5B-Instruct-abliterated.Q3_K_M.gguf", 824179264L),
            VerifiedQuant("Q4_K_S", "Qwen2.5-1.5B-Instruct-abliterated.Q4_K_S.gguf", 940313152L),
            VerifiedQuant("Q4_K_M", "Qwen2.5-1.5B-Instruct-abliterated.Q4_K_M.gguf", 986049088L),
            VerifiedQuant("Q5_K_M", "Qwen2.5-1.5B-Instruct-abliterated.Q5_K_M.gguf", 1125050944L),
            VerifiedQuant("Q6_K", "Qwen2.5-1.5B-Instruct-abliterated.Q6_K.gguf", 1272740416L),
            VerifiedQuant("Q8_0", "Qwen2.5-1.5B-Instruct-abliterated.Q8_0.gguf", 1646573632L)
        ),
        "qwen25-7b-abliterated" to listOf(
            VerifiedQuant("Q2_K", "Qwen2.5-7B-Instruct-abliterated.Q2_K.gguf", 3015941120L),
            VerifiedQuant("Q3_K_M", "Qwen2.5-7B-Instruct-abliterated.Q3_K_M.gguf", 3808392192L),
            VerifiedQuant("Q4_K_S", "Qwen2.5-7B-Instruct-abliterated.Q4_K_S.gguf", 4457769984L),
            VerifiedQuant("Q4_K_M", "Qwen2.5-7B-Instruct-abliterated.Q4_K_M.gguf", 4683074560L),
            VerifiedQuant("Q5_K_M", "Qwen2.5-7B-Instruct-abliterated.Q5_K_M.gguf", 5444832256L),
            VerifiedQuant("Q6_K", "Qwen2.5-7B-Instruct-abliterated.Q6_K.gguf", 6254199808L),
            VerifiedQuant("Q8_0", "Qwen2.5-7B-Instruct-abliterated.Q8_0.gguf", 8098526208L)
        ),
        "llama31-8b-abliterated" to listOf(
            VerifiedQuant("Q2_K", "Meta-Llama-3.1-8B-Instruct-abliterated-Q2_K.gguf", 3179131904L),
            VerifiedQuant("Q3_K_M", "Meta-Llama-3.1-8B-Instruct-abliterated-Q3_K_M.gguf", 4018918400L),
            VerifiedQuant("Q4_K_S", "Meta-Llama-3.1-8B-Instruct-abliterated-Q4_K_S.gguf", 4692669440L),
            VerifiedQuant("Q4_K_M", "Meta-Llama-3.1-8B-Instruct-abliterated-Q4_K_M.gguf", 4920734720L),
            VerifiedQuant("Q5_K_M", "Meta-Llama-3.1-8B-Instruct-abliterated-Q5_K_M.gguf", 5732987904L),
            VerifiedQuant("Q6_K", "Meta-Llama-3.1-8B-Instruct-abliterated-Q6_K.gguf", 6596006912L),
            VerifiedQuant("Q8_0", "Meta-Llama-3.1-8B-Instruct-abliterated-Q8_0.gguf", 8540771328L)
        )
    )

    fun forModel(id: String, defaultQuant: String, defaultFile: String, defaultSize: Long): List<VerifiedQuant> {
        val known = map[id]
        if (!known.isNullOrEmpty()) return known
        return listOf(VerifiedQuant(defaultQuant, defaultFile, defaultSize))
    }

    fun find(id: String, label: String): VerifiedQuant? {
        val wanted = label.trim()
        if (wanted.isEmpty()) return null
        return map[id]?.firstOrNull { it.label.equals(wanted, ignoreCase = true) }
    }
}
