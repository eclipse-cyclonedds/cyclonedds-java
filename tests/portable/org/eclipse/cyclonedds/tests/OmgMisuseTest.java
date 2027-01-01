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
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.omg.dds.core.*;
import org.omg.dds.core.status.Status;
import org.omg.dds.domain.*;
import org.omg.dds.sub.*;
import org.omg.dds.topic.*;
import org.omg.dds.type.TypeSupport;

/** Objects of another provider, environment or participant, and values that do not fit, are refused with a clear error. */
public final class OmgMisuseTest {
    private OmgMisuseTest() {}
    interface Operation { void run() throws Exception; }
    private static void rejects(Class<? extends Throwable> expected, String message, Operation operation) {
        try { operation.run(); }
        catch (Throwable error) {
            if (expected.isInstance(error) && String.valueOf(error.getMessage()).contains(message)) return;
            throw new AssertionError("Expected " + expected.getSimpleName() + ": " + message, error);
        }
        throw new AssertionError("Expected " + expected.getSimpleName() + ": " + message);
    }
    private static void await(BooleanSupplier predicate) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!predicate.getAsBoolean()) {
            if (System.nanoTime() > deadline) throw new AssertionError("Timed out");
            Thread.sleep(5);
        }
    }
    /** An object that implements the interface, but was not made by the provider. */
    private static Object foreign(Class<?> type) {
        return Proxy.newProxyInstance(OmgMisuseTest.class.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> null);
    }
    @SuppressWarnings("unchecked")
    private static void samples(DataReader<Message> reader) {
        var selector = (DataReader.Selector<Message>) foreign(DataReader.Selector.class);
        rejects(IllegalArgumentException.class, "Foreign reader selector", () -> reader.read(selector));
        rejects(IllegalArgumentException.class, "Foreign reader selector", () -> reader.take(new ArrayList<>(), selector));
        // A list may contain anything; only samples of this provider are used again.
        var other = (Sample<Message>) foreign(Sample.class);
        var list = new ArrayList<Sample<Message>>(List.of(other));
        assert reader.read(list, reader.select()) == list && list.size() == 1;
        assert list.get(0) != other && list.get(0).getData().equals(new Message(1, "kept"));
    }
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void statuses(DataReader<Message> reader) {
        rejects(IllegalArgumentException.class, "Unknown status class", () -> reader.setListener(null, Set.of(Status.class)));
        rejects(IllegalArgumentException.class, "Unknown status class", () -> reader.setListener(null, (Collection) Set.of(String.class)));
    }
    private static boolean discovered(DomainParticipant participant, String topic) {
        for (var handle : participant.getDiscoveredTopics()) {
            try { if (participant.getDiscoveredTopicData(handle).getName().equals(topic)) return true; }
            catch (PreconditionNotMetException left) { } // Between the two calls.
        }
        return false;
    }
    private static void builtinReaders(ServiceEnvironment env, DomainParticipant participant) throws Exception {
        var factory = DomainParticipantFactory.getInstance(env);
        var builtin = participant.getBuiltinSubscriber();
        DataReader<PublicationBuiltinTopicData> publications = builtin.lookupDataReader("DCPSPublication");
        assert publications.select().maxSamples(0).read(null).isEmpty();
        assert publications.select().dataState(builtin.createDataState()).read(null).isEmpty() : "No state was asked for";
        var first = publications.select().read(null);
        assert !first.isEmpty() && first.stream().allMatch(sample -> sample.getSampleState() == SampleState.NOT_READ);

        // A participant that has left is not known any more, and neither is a topic that only it had.
        var leaving = factory.createParticipant(participant.getDomainId(), participant.getQos(), null, null);
        var handle = leaving.getInstanceHandle();
        assert leaving != participant;
        await(() -> participant.getDiscoveredParticipants().contains(handle));
        assert participant.getDiscoveredParticipantData(handle) != null;
        DataReader<TopicBuiltinTopicData> topicReader = builtin.lookupDataReader("DCPSTopic");
        boolean topics = topicReader != null; // Depends on the core build.
        if (topics) topicReader.close(); // Only releases the reference of the lookup.
        leaving.createTopic("Leaving", Message.class);
        if (topics) await(() -> discovered(participant, "Leaving"));
        leaving.close();
        await(() -> !participant.getDiscoveredParticipants().contains(handle));
        if (topics) await(() -> !discovered(participant, "Leaving"));
        rejects(PreconditionNotMetException.class, "Unknown discovery handle", () -> participant.getDiscoveredParticipantData(handle));

        // The application may close a built-in reader, and gets all of them back after closing their subscriber.
        for (String name : List.of("DCPSParticipant", "DCPSTopic")) {
            DataReader<?> reader = builtin.lookupDataReader(name);
            if (reader == null) { // This core was built without topic discovery.
                rejects(UnsupportedOperationException.class, "Topic discovery is disabled", participant::getDiscoveredTopics);
                continue;
            }
            reader.close(); reader.close(); // The lookup above holds a second reference.
            rejects(PreconditionNotMetException.class, "Built-in reader is closed",
                name.equals("DCPSTopic") ? participant::getDiscoveredTopics : participant::getDiscoveredParticipants);
        }
        while (participant.getBuiltinSubscriber() == builtin) builtin.close();
        assert !participant.getDiscoveredParticipants().contains(participant.getInstanceHandle());
        assert participant.getBuiltinSubscriber().lookupDataReader("DCPSParticipant") != null;
    }
    public static void main(String[] args) throws Exception {
        var env = ServiceEnvironment.createInstance(OmgMisuseTest.class.getClassLoader());
        var factory = DomainParticipantFactory.getInstance(env);
        rejects(IllegalArgumentException.class, "Domain must be nonnegative", () -> factory.createParticipant(-2));
        rejects(DDSException.class, "create_participant", () -> factory.createParticipant(Integer.MAX_VALUE)); // No ports for this domain.
        try (var participant = factory.createParticipant(100);
             var topic = participant.createTopic("Misuse", Message.class);
             var publisher = participant.createPublisher(); var subscriber = participant.createSubscriber();
             var writer = publisher.createDataWriter(topic); var reader = subscriber.createDataReader(topic)) {
            assert publisher.toString().equals("CycloneDDS PUBLISHER") && topic.toString().equals("CycloneDDS TOPIC Misuse");

            var another = ServiceEnvironment.createInstance(OmgMisuseTest.class.getClassLoader());
            var support = TypeSupport.newTypeSupport(Message.class, another);
            rejects(IllegalArgumentException.class, "type support from this environment", () -> participant.createTopic("Foreign", support));
            assert participant.lookupTopicDescription("Foreign") == null;

            // A filtered topic belongs to its participant as well.
            try (var filtered = participant.createContentFilteredTopic("MisuseFiltered", topic, "id = 1", List.of());
                 var other = factory.createParticipant(100, participant.getQos(), null, null); var otherSubscriber = other.createSubscriber()) {
                rejects(IllegalArgumentException.class, "another participant", () -> otherSubscriber.createDataReader(filtered));
            }

            await(() -> !writer.getMatchedSubscriptions().isEmpty());
            writer.write(new Message(1, "kept"));
            writer.waitForAcknowledgments(Long.MAX_VALUE, TimeUnit.SECONDS); // The largest value means no limit.
            samples(reader); statuses(reader);
            rejects(IllegalArgumentException.class, "Instance handle or sample is required",
                () -> writer.dispose(InstanceHandle.nilHandle(env), null));
            builtinReaders(env, participant);

            // None of this has an effect on the entities.
            writer.dispose(writer.lookupInstance(new Message(1, "")), null);
            writer.waitForAcknowledgments(5, TimeUnit.SECONDS);
            var samples = reader.select().take(null);
            assert samples.get(0).getInstanceState() == InstanceState.NOT_ALIVE_DISPOSED : samples;
            writer.write(new Message(2, "works"));
            writer.waitForAcknowledgments(5, TimeUnit.SECONDS);
            samples = reader.select().take(null);
            assert samples.size() == 1 && samples.get(0).getData().equals(new Message(2, "works"));
        }
        System.out.println("Misuse: foreign objects, unknown values and closed built-in readers passed");
    }
}
