package com.example.ds.raft.rpc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.ds.raft.config.RaftProperties;
import com.example.ds.raft.transport.NetworkPartition;
import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

class IntegrationFixtureIsolationTest {

    @Test
    void partitionBeansExistOnlyWhenTheIntegrationTestProfileIsActive() {
        try (AnnotationConfigApplicationContext production = contextWithProfiles()) {
            assertFalse(production.containsBeanDefinition("networkPartition"));
            assertFalse(production.containsBeanDefinition("integrationTestPartitionController"));
        }

        try (AnnotationConfigApplicationContext integration = contextWithProfiles("integration-test")) {
            assertTrue(integration.containsBeanDefinition("networkPartition"));
            assertTrue(integration.containsBeanDefinition("integrationTestPartitionController"));
        }
    }

    private static AnnotationConfigApplicationContext contextWithProfiles(String... profiles) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment().setActiveProfiles(profiles);
        context.registerBean(RaftProperties.class, IntegrationFixtureIsolationTest::properties);
        context.register(NetworkPartition.class, IntegrationTestPartitionController.class);
        context.refresh();
        return context;
    }

    private static RaftProperties properties() {
        RaftProperties properties = new RaftProperties();
        properties.setNodeId("n1");
        properties.setMembers(Map.of(
                "n1", URI.create("http://127.0.0.1:8081"),
                "n2", URI.create("http://127.0.0.1:8082"),
                "n3", URI.create("http://127.0.0.1:8083")));
        return properties;
    }
}
