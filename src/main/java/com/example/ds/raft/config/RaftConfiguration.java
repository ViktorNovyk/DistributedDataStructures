package com.example.ds.raft.config;

import com.example.ds.raft.core.ElectionTimer;
import com.example.ds.raft.core.RaftClusterConfig;
import com.example.ds.raft.core.RaftNode;
import com.example.ds.raft.transport.HttpRaftTransport;
import com.example.ds.raft.transport.NetworkPartition;
import com.example.ds.raft.transport.RaftTransport;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.random.RandomGenerator;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.client.RestClient;

/** Production composition root for the Raft runtime graph. */
@Configuration
public class RaftConfiguration {

    @Bean(destroyMethod = "shutdown")
    ScheduledExecutorService raftScheduler() {
        return Executors.newScheduledThreadPool(2);
    }

    @Bean(destroyMethod = "shutdown")
    ExecutorService raftRpcExecutor() {
        return Executors.newFixedThreadPool(4);
    }

    @Bean
    RaftClusterConfig raftClusterConfig(RaftProperties properties) {
        properties.validate();
        return new RaftClusterConfig(properties.getNodeId(), properties.memberIds());
    }

    @Bean
    RestClient raftRestClient(RaftProperties properties, RaftClusterConfig clusterConfig) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.getPeerRpcTimeout());
        requestFactory.setReadTimeout(properties.getPeerRpcTimeout());
        return RestClient.builder().requestFactory(requestFactory).build();
    }

    @Bean
    RaftTransport raftTransport(
            RaftProperties properties,
            RestClient raftRestClient,
            ExecutorService raftRpcExecutor,
            ObjectProvider<NetworkPartition> networkPartition) {
        return new HttpRaftTransport(
                properties, raftRestClient, raftRpcExecutor, networkPartition.getIfAvailable(NetworkPartition::unrestricted));
    }

    @Bean
    RaftNode raftNode(
            RaftProperties properties,
            RaftClusterConfig clusterConfig,
            RaftTransport raftTransport,
            ScheduledExecutorService raftScheduler) {
        ElectionTimer.Scheduler scheduler = ElectionTimer.Scheduler.from(raftScheduler);
        ElectionTimer electionTimer = new ElectionTimer(
                properties.getElectionTimeoutMin(), properties.getElectionTimeoutMax(), RandomGenerator.getDefault(), scheduler);
        return new RaftNode(
                clusterConfig,
                raftTransport,
                electionTimer,
                scheduler,
                properties.getHeartbeatInterval(),
                properties.getClientCommitTimeout());
    }
}
