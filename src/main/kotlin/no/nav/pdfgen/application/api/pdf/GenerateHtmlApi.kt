package no.nav.pdfgen.application.api.pdf

import com.fasterxml.jackson.databind.JsonNode
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.request.requirePathParameter
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import no.nav.pdfgen.Environment
import no.nav.pdfgen.application.api.APPLICATION_NAME_PARAMETER
import no.nav.pdfgen.application.api.ApiMessages
import no.nav.pdfgen.application.api.TEMPLATE_PARAMETER
import no.nav.pdfgen.core.pdf.createHtml
import no.nav.pdfgen.core.pdf.createHtmlFromTemplateData
import no.nav.pdfgen.logger
import kotlin.time.TimeSource

fun Route.registerGenerateHtmlApi(env: Environment = Environment()) {
    if (env.enableHtmlEndpoint) {
        if (!env.disablePdfGet) {
            get("/{applicationName}/{template}") {
                val template = call.requirePathParameter(TEMPLATE_PARAMETER)
                val applicationName = call.requirePathParameter(APPLICATION_NAME_PARAMETER)
                createHtmlFromTemplateData(
                    template = template,
                    directoryName = applicationName,
                )?.let {
                    call.respondText(
                        contentType = ContentType.Text.Html,
                        text = it,
                    )
                } ?: call.respondText(
                    status = HttpStatusCode.NotFound,
                    text = ApiMessages.TEMPLATE_OR_APPLICATION_NOT_FOUND,
                )
            }
        }

        post("/{applicationName}/{template}") {
            val template = call.requirePathParameter(TEMPLATE_PARAMETER)
            val applicationName = call.requirePathParameter(APPLICATION_NAME_PARAMETER)
            val jsonNode: JsonNode = call.receive()

            val stopwatch = TimeSource.Monotonic.markNow()

            createHtml(
                template = template,
                directoryName = applicationName,
                jsonPayload = jsonNode,
            )?.let {
                call.respondText(
                    contentType = ContentType.Text.Html,
                    text = it,
                )

                logger.info("Done generating HTML in ${stopwatch.elapsedNow().inWholeMilliseconds}ms")
            } ?: call.respondText(
                status = HttpStatusCode.NotFound,
                text = ApiMessages.TEMPLATE_OR_APPLICATION_NOT_FOUND,
            )
        }
    }
}
