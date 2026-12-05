package com.edupulse.rag.retrieval;

import com.edupulse.rag.controller.ComplianceRagController;
import com.edupulse.rag.controller.InternalRetrievalController;
import com.edupulse.rag.preretrieval.MultiQueryExpander;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "eureka.client.enabled=false")
class DemoRetrievalConfigurationTest {
    @Autowired
    private ApplicationContext context;

    @Test
    void startsTheDemoWithoutDatabaseOrConnectedRetriever() {
        assertThat(context.getBeansOfType(ComplianceRagController.class)).hasSize(1);
        assertThat(context.getBeansOfType(InternalRetrievalController.class)).isEmpty();
        assertThat(context.getBeansOfType(DataSource.class)).isEmpty();
        assertThat(context.getBeansOfType(RankedChunkRetriever.class)).isEmpty();
        assertThat(context.getBeansOfType(MultiQueryExpander.AlternativesProvider.class)).isEmpty();
    }
}
