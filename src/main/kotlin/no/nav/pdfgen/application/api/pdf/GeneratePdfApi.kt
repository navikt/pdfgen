package no.nav.pdfgen.application.api.pdf

import com.fasterxml.jackson.databind.JsonNode
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.contentType
import io.ktor.server.request.receive
import io.ktor.server.request.receiveText
import io.ktor.server.request.requirePathParameter
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.micrometer.core.instrument.MeterRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import no.nav.pdfgen.Environment
import no.nav.pdfgen.application.api.APPLICATION_NAME_PARAMETER
import no.nav.pdfgen.application.api.ApiMessages
import no.nav.pdfgen.application.api.TEMPLATE_PARAMETER
import no.nav.pdfgen.application.metrics.PdfRenderingMetric
import no.nav.pdfgen.application.metrics.recordPdfRendering
import no.nav.pdfgen.core.pdf.createHtml
import no.nav.pdfgen.core.pdf.createHtmlFromTemplateData
import no.nav.pdfgen.core.pdf.createPDFA
import no.nav.pdfgen.logger
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.time.TimeSource

fun Route.registerGeneratePdfApi(
    env: Environment,
    meterRegistry: MeterRegistry,
) {
    if (!env.disablePdfGet) {
        get("/{applicationName}/{template}") {
            val template = call.requirePathParameter(TEMPLATE_PARAMETER)
            val applicationName = call.requirePathParameter(APPLICATION_NAME_PARAMETER)

            val html = withContext(Dispatchers.IO) {
                createHtmlFromTemplateData(
                    template = template,
                    directoryName = applicationName,
                )
            } ?: run {
                call.respondText(
                    status = HttpStatusCode.NotFound,
                    text = ApiMessages.TEMPLATE_OR_APPLICATION_NOT_FOUND,
                )
                return@get
            }

            val pdfBytes = renderTemplatePdf(
                html = html,
                meterRegistry = meterRegistry,
            )

            call.respondBytes(
                bytes = pdfBytes,
                contentType = ContentType.Application.Pdf,
            )
        }
    }

    post("/{applicationName}/{template}") {
        val template = call.requirePathParameter(TEMPLATE_PARAMETER)
        val applicationName = call.requirePathParameter(APPLICATION_NAME_PARAMETER)
        val jsonNode: JsonNode = call.receive()

        val stopwatch = TimeSource.Monotonic.markNow()

        val html = withContext(Dispatchers.IO) {
            createHtml(
                template = template,
                directoryName = applicationName,
                jsonPayload = jsonNode,
            )
        } ?: run {
            call.respondText(
                status = HttpStatusCode.NotFound,
                text = ApiMessages.TEMPLATE_OR_APPLICATION_NOT_FOUND,
            )
            return@post
        }

        val pdfBytes = renderTemplatePdf(
            html = html,
            meterRegistry = meterRegistry,
        )

        call.respondBytes(
            bytes = pdfBytes,
            contentType = ContentType.Application.Pdf,
        )

        logger.info("Done generating PDF in ${stopwatch.elapsedNow().inWholeMilliseconds}ms")
    }

    post("/html/{applicationName}") {
        val applicationName = call.requirePathParameter(APPLICATION_NAME_PARAMETER)
        val stopwatch = TimeSource.Monotonic.markNow()

        try {
            val html = call.receiveText()
            val pdfBytes = withContext(Dispatchers.IO) {
                createPDFA(html)
            }

            call.respondBytes(
                bytes = pdfBytes,
                contentType = ContentType.Application.Pdf,
            )
        } finally {
            val elapsedDuration = stopwatch.elapsedNow()

            recordPdfRendering(
                meterRegistry = meterRegistry,
                templateType = PdfRenderingMetric.TEMPLATE_TYPE_HTML_CONVERSION,
                durationNanos = elapsedDuration.inWholeNanoseconds,
            )
        }

        logger.info("Generated PDF using HTML template for $applicationName in ${stopwatch.elapsedNow().inWholeMilliseconds}ms")
    }

    post("/image/{applicationName}") {
        val applicationName = call.requirePathParameter(APPLICATION_NAME_PARAMETER)
        var generatedPdf = false

        val stopwatch = TimeSource.Monotonic.markNow()

        try {
            when (call.request.contentType()) {
                ContentType.Image.JPEG,
                ContentType.Image.PNG,
                -> {
                    withContext(Dispatchers.IO) {
                        call.receive<InputStream>().use { inputStream ->
                            ByteArrayOutputStream().use { outputStream ->
                                try {
                                    createPDFA(
                                        imageStream = inputStream,
                                        outputStream = outputStream,
                                    )

                                    call.respondBytes(
                                        contentType = ContentType.Application.Pdf,
                                        bytes = outputStream.toByteArray(),
                                    )

                                    generatedPdf = true
                                } catch (e: IllegalArgumentException) {
                                    logger.error("Klarte ikke å behandle bilde for $applicationName", e)
                                    call.respondText(
                                        status = HttpStatusCode.UnprocessableEntity,
                                        text = "Bildet kunne ikke konverteres til PDF. " +
                                            "Kontroller at filen er et gyldig JPEG- eller PNG-bilde.",
                                    )
                                }
                            }
                        }
                    }
                }

                else -> call.respond(HttpStatusCode.UnsupportedMediaType)
            }
        } finally {
            val elapsedDuration = stopwatch.elapsedNow()

            recordPdfRendering(
                meterRegistry = meterRegistry,
                templateType = PdfRenderingMetric.TEMPLATE_TYPE_IMAGE_CONVERSION,
                durationNanos = elapsedDuration.inWholeNanoseconds,
            )

            if (generatedPdf) {
                logger.info("Generated PDF using image for $applicationName in ${elapsedDuration.inWholeMilliseconds}ms")
            }
        }
    }
}

private suspend fun renderTemplatePdf(
    html: String,
    meterRegistry: MeterRegistry,
): ByteArray {
    val stopwatch = TimeSource.Monotonic.markNow()

    return withContext(Dispatchers.IO) {
        try {
            createPDFA(html)
        } finally {
            recordPdfRendering(
                meterRegistry = meterRegistry,
                templateType = PdfRenderingMetric.TEMPLATE_TYPE_TEMPLATE,
                durationNanos = stopwatch.elapsedNow().inWholeNanoseconds,
            )
        }
    }
}
