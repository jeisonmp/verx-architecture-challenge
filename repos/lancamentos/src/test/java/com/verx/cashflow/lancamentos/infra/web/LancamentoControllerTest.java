// Copyright (C) 2026 MAX JEISON PRASS TECNOLOGIA LTDA (CNPJ 26.360.770/0001-39)
// All rights reserved.
// PROPRIETARY AND CONFIDENTIAL.
// No part of this software may be reproduced, distributed, or transmitted
// in any form or by any means without express written permission.

package com.verx.cashflow.lancamentos.infra.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.verx.cashflow.lancamentos.application.CriarLancamentoService;
import com.verx.cashflow.lancamentos.domain.Lancamento;
import com.verx.cashflow.lancamentos.domain.TipoLancamento;

/**
 * Teste unitário do adapter HTTP {@code POST /lancamentos} (MockMvc standalone +
 * mock do caso de uso) — cobre {@link LancamentoController}, {@link ApiExceptionHandler},
 * {@link LancamentoResponse} e a validação de {@link LancamentoRequest} sem depender
 * de PostgreSQL/Docker (US-002).
 */
class LancamentoControllerTest {

    private CriarLancamentoService service;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(CriarLancamentoService.class);

        ObjectMapper objectMapper = new ObjectMapper()
                .findAndRegisterModules()
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        LancamentoController controller = new LancamentoController(service);

        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .setControllerAdvice(new ApiExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void postLancamentoValidoRetorna201ComLocationECorpo() throws Exception {
        UUID id = UUID.randomUUID();
        OffsetDateTime data = OffsetDateTime.parse("2026-11-21T10:00:00Z");
        OffsetDateTime criadoEm = OffsetDateTime.parse("2026-11-21T10:00:01Z");
        Lancamento lancamento = new Lancamento(
                id, TipoLancamento.ENTRADA, new BigDecimal("150.00"), data,
                "Venda — pagamento recebido", criadoEm);

        when(service.criar(any(), any(), any(), any())).thenReturn(lancamento);

        String body = """
                {"tipo":"ENTRADA","valor":150.00,"data":"2026-11-21T10:00:00Z","descricao":"Venda — pagamento recebido"}
                """;

        mockMvc.perform(post("/lancamentos")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/lancamentos/" + id))
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.tipo").value("ENTRADA"))
                .andExpect(jsonPath("$.valor").isNumber())
                .andExpect(jsonPath("$.descricao").value("Venda — pagamento recebido"))
                .andExpect(jsonPath("$.criadoEm").isNotEmpty());

        verify(service).criar(TipoLancamento.ENTRADA, new BigDecimal("150.00"), data,
                "Venda — pagamento recebido");
    }

    @Test
    void postLancamentoComValorZeradoOuDescricaoVaziaRetorna400SemChamarServico() throws Exception {
        String body = """
                {"tipo":"ENTRADA","valor":0,"data":"2026-11-21T10:00:00Z","descricao":""}
                """;

        mockMvc.perform(post("/lancamentos")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());

        verify(service, never()).criar(any(), any(), any(), any());
    }

    @Test
    void postLancamentoComTipoDesconhecidoRetorna400() throws Exception {
        String body = """
                {"tipo":"INVALIDO","valor":10.00,"data":"2026-11-21T10:00:00Z","descricao":"x"}
                """;

        mockMvc.perform(post("/lancamentos")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    void postLancamentoComCorpoIlegivelRetorna400() throws Exception {
        mockMvc.perform(post("/lancamentos")
                        .contentType(MediaType.APPLICATION_JSON).content("{ json invalido"))
                .andExpect(status().isBadRequest());
    }
}
