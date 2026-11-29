package com.sophub.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Zeitmessung: Schreibt jede Anfrage ans Backend, die laenger als eine Sekunde dauert, ins Log.
 * So sieht man im Terminal sofort, welche Aktion die Webseite ausbremst, z.B.
 * "Langsame Anfrage: PUT /sop/api/projekte/12 dauerte 4210 ms (Status 200)".
 */
@Component
public class LangsameAnfragenFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(LangsameAnfragenFilter.class);
    private static final long GRENZE_MS = 1000;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.currentTimeMillis();
        try {
            chain.doFilter(request, response);
        } finally {
            long dauer = System.currentTimeMillis() - start;
            if (dauer > GRENZE_MS) {
                log.warn("Langsame Anfrage: {} {} dauerte {} ms (Status {})",
                        request.getMethod(), request.getRequestURI(), dauer, response.getStatus());
            }
        }
    }
}