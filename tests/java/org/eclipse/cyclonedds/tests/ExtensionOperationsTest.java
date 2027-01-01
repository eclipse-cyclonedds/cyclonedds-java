/*
 * Copyright(c) 2026 Sven Trittler
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0, or the Eclipse Distribution License
 * v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
*/

package org.eclipse.cyclonedds.tests;

import HelloWorld.Message;
import java.util.*;
import java.util.concurrent.*;
import org.eclipse.cyclonedds.omg.CycloneEntities;
import org.omg.dds.core.*;
import org.omg.dds.core.policy.PolicyFactory;
import org.omg.dds.domain.DomainParticipantFactory;
import org.omg.dds.pub.DataWriter;
import org.omg.dds.sub.*;
import org.omg.dds.topic.*;

/** Write-dispose, argument checks of the Cyclone extensions and exhaustion of the native query trampolines. */
public final class ExtensionOperationsTest {
    private ExtensionOperationsTest() {}
    /** Query conditions supported by the core for one reader, and native query callbacks shared by all readers of a process. */
    private static final int READER_LIMIT = 32, PROCESS_LIMIT = 64;

    private static void writeDispose(DataWriter<Message> writer, DataReader<Message> reader) throws Exception {
        CycloneEntities.writeDispose(writer, new Message(1, "last words"));
        CycloneEntities.writeDispose(writer, new Message(2, "timed"), 7, TimeUnit.SECONDS);
        CycloneEntities.flush(writer);
        writer.waitForAcknowledgments(5, TimeUnit.SECONDS);
        var samples = reader.select().take(null);
        assert samples.size() == 2 : samples.size();
        for (var sample : samples) {
            assert sample.getInstanceState() == InstanceState.NOT_ALIVE_DISPOSED && sample.getData() != null;
            if (sample.getData().get_id() == 2) assert sample.getSourceTimestamp().getTime(TimeUnit.SECONDS) == 7;
            else assert sample.getData().equals(new Message(1, "last words"));
        }
        Checks.rejects(IllegalArgumentException.class, () -> CycloneEntities.writeDispose(writer, new Message(1, ""), -1, TimeUnit.SECONDS));
        Checks.rejects(NullPointerException.class, () -> CycloneEntities.writeDispose(writer, null));
    }
    private static void arguments(DataWriter<Message> writer, DataReader<Message> reader) throws Exception {
        @SuppressWarnings({"unchecked", "rawtypes"}) var wrongReader = (DataReader<Message>) (DataReader) java.lang.reflect.Proxy.newProxyInstance(
            ExtensionOperationsTest.class.getClassLoader(), new Class<?>[]{DataReader.class}, (proxy, method, args) -> null);
        Checks.rejects(IllegalArgumentException.class, () -> CycloneEntities.waitDataAsync(wrongReader));
        Checks.rejects(IllegalArgumentException.class, () -> CycloneEntities.getNativeQos(null));
        try (var query = CycloneEntities.createQueryCondition(reader, message -> message.get_id() > 5)) {
            writer.write(new Message(5, "")); writer.write(new Message(6, "")); writer.waitForAcknowledgments(5, TimeUnit.SECONDS);
            Checks.rejects(IllegalArgumentException.class, () -> CycloneEntities.read(reader, query, -1));
            Checks.rejects(IllegalArgumentException.class, () -> CycloneEntities.take(reader, query, 65537));
            assert CycloneEntities.read(reader, query, 0).isEmpty();
            assert CycloneEntities.take(reader, query, 10).stream().map(s -> s.getData().get_id()).toList().equals(List.of(6));
            try (var second = reader.getParent().<Message>createDataReader(reader.getTopicDescription())) {
                Checks.rejects(IllegalArgumentException.class, () -> CycloneEntities.take(second, query, 1));
            }
        }
        assert reader.select().take(null).size() == 1;
        // A sample without data is returned without asking the predicate.
        try (var query = CycloneEntities.createQueryCondition(reader, message -> message.get_id() == 5)) {
            writer.dispose(writer.lookupInstance(new Message(5, ""))); writer.waitForAcknowledgments(5, TimeUnit.SECONDS);
            var samples = CycloneEntities.take(reader, query, 10);
            assert samples.size() == 1 && samples.get(0).getData() == null;
            assert samples.get(0).getInstanceState() == InstanceState.NOT_ALIVE_DISPOSED;
        }
        var subscriber = reader.getParent(); var participant = subscriber.getParent();
        assert CycloneEntities.getNativeQos((Topic<Message>) reader.getTopicDescription()) instanceof TopicQos;
        assert CycloneEntities.getNativeQos(subscriber) instanceof SubscriberQos;
        DataReader<PublicationBuiltinTopicData> publications = participant.getBuiltinSubscriber().lookupDataReader("DCPSPublication");
        Checks.rejects(UnsupportedOperationException.class, () -> CycloneEntities.createQueryCondition(publications, data -> true));
        publications.close();
    }
    private static void queryLimit(DataWriter<Message> writer, DataReader<Message> reader, DataReader<Message> second) throws Exception {
        var queries = new ArrayList<QueryCondition<Message>>();
        try {
            for (int i = 0; i < READER_LIMIT; i++) queries.add(reader.createQueryCondition("id = %0", List.of(Integer.toString(i))));
            Checks.rejects(OutOfResourcesException.class, () -> reader.createQueryCondition("id = 1", List.of()));
            // The failed creation must not consume a process-wide slot.
            for (int i = READER_LIMIT; i < PROCESS_LIMIT; i++) queries.add(second.createQueryCondition("id = %0", List.of(Integer.toString(i))));
            queries.remove(0).close();
            queries.add(reader.createQueryCondition("id = %0", List.of("0")));
            Checks.rejects(OutOfResourcesException.class, () -> CycloneEntities.createQueryCondition(reader, message -> true));
            // A parameter update needs a free slot; without one the existing query must stay in effect.
            var last = queries.get(PROCESS_LIMIT - 1);
            var before = last.getQueryParameters();
            Checks.rejects(OutOfResourcesException.class, () -> last.setQueryParameters(List.of("9")));
            assert last.getQueryParameters().equals(before);
            // Every slot evaluates its own predicate.
            for (int i = 0; i < PROCESS_LIMIT; i++) writer.write(new Message(i, ""));
            writer.waitForAcknowledgments(5, TimeUnit.SECONDS);
            for (var query : queries) assert query.getTriggerValue() : query.getQueryParameters();
            assert reader.select().take(null).size() == PROCESS_LIMIT && second.select().take(null).size() == PROCESS_LIMIT;
            for (var query : queries) assert !query.getTriggerValue() : query.getQueryParameters();
            queries.remove(0).close();
            last.setQueryParameters(List.of("9"));
            assert last.getQueryParameters().equals(List.of("9"));
        } finally { for (var query : queries) query.close(); }
        // Released slots can be used again.
        for (int i = 0; i < 2 * PROCESS_LIMIT; i++) reader.createQueryCondition("id = 1", List.of()).close();
    }
    public static void main(String[] args) throws Exception {
        var env = ServiceEnvironment.createInstance(ExtensionOperationsTest.class.getClassLoader());
        var policies = PolicyFactory.getPolicyFactory(env);
        try (var participant = DomainParticipantFactory.getInstance(env).createParticipant(113);
             var topic = participant.createTopic("ExtensionOperations", Message.class);
             var publisher = participant.createPublisher(); var subscriber = participant.createSubscriber();
             var writer = publisher.createDataWriter(topic, publisher.getDefaultDataWriterQos().withPolicy(policies.History().withKeepAll()));
             var reader = subscriber.createDataReader(topic, subscriber.getDefaultDataReaderQos().withPolicies(policies.History().withKeepAll(), policies.Reliability().withReliable()))) {
            Checks.await(() -> !writer.getMatchedSubscriptions().isEmpty());
            writeDispose(writer, reader); arguments(writer, reader);
            try (var second = subscriber.createDataReader(topic, reader.getQos())) {
                Checks.await(() -> writer.getMatchedSubscriptions().size() == 2);
                queryLimit(writer, reader, second);
            }
        }
        System.out.println("Extensions: write-dispose, argument checks and query slot exhaustion passed");
    }
}
