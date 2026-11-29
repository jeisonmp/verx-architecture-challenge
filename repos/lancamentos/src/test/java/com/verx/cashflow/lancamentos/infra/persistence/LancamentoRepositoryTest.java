// Copyright (C) 2026 MAX JEISON PRASS TECNOLOGIA LTDA (CNPJ 26.360.770/0001-39)
// All rights reserved.
// PROPRIETARY AND CONFIDENTIAL.
// No part of this software may be reproduced, distributed, or transmitted
// in any form or by any means without express written permission.

package com.verx.cashflow.lancamentos.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.jdbi.v3.core.statement.StatementContext;
import org.junit.jupiter.api.Test;

import com.verx.cashflow.lancamentos.domain.Lancamento;
import com.verx.cashflow.lancamentos.domain.OutboxEvent;
import com.verx.cashflow.lancamentos.domain.TipoLancamento;

/**
 * Teste unitário do {@link LancamentoRepository} (SQL Object JDBI) sem PostgreSQL/Docker:
 * exercita o default method {@code gravarLancamentoEOutbox} (Transactional Outbox) e o
 * {@code OutboxEventMapper} do claim (US-002/US-003) — complementa os testes de integração
 * Testcontainers, que são pulados quando o daemon Docker não está disponível no runner.
 */
class LancamentoRepositoryTest {

    @Test
    void gravarLancamentoEOutboxChamaOsDoisInsertsComInvariantesDoCaminhoDeEscrita() {
        LancamentoRepository repository = mock(LancamentoRepository.class, CALLS_REAL_METHODS);

        UUID id = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime data = OffsetDateTime.parse("2026-11-21T10:00:00Z");
        Lancamento lancamento = new Lancamento(
                id, TipoLancamento.ENTRADA, new BigDecimal("150.00"), data,
                "Venda — pagamento recebido", OffsetDateTime.parse("2026-11-21T10:00:01Z"));

        repository.gravarLancamentoEOutbox(lancamento, eventId, "lancamento.criado",
                "{\"schemaVersion\":1}");

        verify(repository).insertLancamento(id, "ENTRADA", new BigDecimal("150.00"), data,
                "Venda — pagamento recebido");
        verify(repository).insertOutboxEvent(eventId, id, "lancamento.criado",
                "{\"schemaVersion\":1}", 1, "PENDING", 0);
    }

    @Test
    void outboxEventMapperMapeiaLinhaPendenteParaOutboxEvent() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        StatementContext ctx = mock(StatementContext.class);

        UUID id = UUID.randomUUID();
        UUID aggregateId = UUID.randomUUID();
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getObject("aggregate_id", UUID.class)).thenReturn(aggregateId);
        when(rs.getString("topic")).thenReturn("lancamento.criado");
        when(rs.getString("payload")).thenReturn("{\"schemaVersion\":1}");

        LancamentoRepository.OutboxEventMapper mapper = new LancamentoRepository.OutboxEventMapper();
        OutboxEvent event = mapper.map(rs, ctx);

        assertThat(event.id()).isEqualTo(id);
        assertThat(event.aggregateId()).isEqualTo(aggregateId);
        assertThat(event.topic()).isEqualTo("lancamento.criado");
        assertThat(event.payload()).isEqualTo("{\"schemaVersion\":1}");
    }
}
