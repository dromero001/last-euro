package io.github.dromero001.lasteuro.service

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import org.springframework.boot.test.web.server.LocalServerPort

abstract class HttpIntegrationSpec extends IntegrationSpec {

    @LocalServerPort int port

    protected Map post(String path, Map body) {
        def request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
                .header('Content-Type', 'application/json')
                .POST(HttpRequest.BodyPublishers.ofString(JsonOutput.toJson(body))).build()
        def response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        [status: response.statusCode(), headers: response.headers().map(), body: response.body() ? new JsonSlurper().parseText(response.body()) : null]
    }
}
