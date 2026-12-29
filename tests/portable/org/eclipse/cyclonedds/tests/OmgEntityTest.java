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
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.omg.dds.core.*;
import org.omg.dds.core.policy.*;
import org.omg.dds.core.status.*;
import org.omg.dds.domain.DomainParticipantFactory;
import org.omg.dds.sub.*;
import org.omg.dds.topic.*;

/** Less common overloads, argument checks and status snapshots of entities, conditions and sample iterators. */
public final class OmgEntityTest {
    private OmgEntityTest() {}
    interface Operation { void run() throws Exception; }
    private static void rejects(Class<? extends Throwable> expected, Operation operation) {
        try { operation.run(); }
        catch (Throwable error) { if (expected.isInstance(error)) return; throw new AssertionError(error); }
        throw new AssertionError("Expected " + expected.getName());
    }
    private static void await(BooleanSupplier predicate) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!predicate.getAsBoolean()) {
            if (System.nanoTime() > deadline) throw new AssertionError("Timed out");
            Thread.sleep(2);
        }
    }
    private static void waitSets(ServiceEnvironment env) throws Exception {
        var ws = WaitSet.newWaitSet(env); var guard = GuardCondition.newGuardCondition(env);
        try {
            assert ws.getEnvironment() == env && guard.getEnvironment() == env;
            ws.attachCondition(guard);
            guard.setTriggerValue(true);
            ws.waitForConditions();
            List<Condition> active = new ArrayList<>(List.of(guard, guard)); // Earlier contents are replaced.
            ws.waitForConditions(active); assert active.equals(List.of(guard));
            ws.waitForConditions(Duration.zeroDuration(env)); ws.waitForConditions(Duration.infiniteDuration(env));
            ws.waitForConditions(active, Duration.newDuration(1, TimeUnit.SECONDS, env)); assert active.equals(List.of(guard));
            guard.setTriggerValue(false);
            rejects(TimeoutException.class, () -> ws.waitForConditions(active, Duration.newDuration(5, TimeUnit.MILLISECONDS, env)));
            assert active.isEmpty();
            rejects(TimeoutException.class, () -> ws.waitForConditions(Duration.zeroDuration(env)));
            rejects(IllegalArgumentException.class, () -> ws.waitForConditions(-1, TimeUnit.SECONDS));
            rejects(NullPointerException.class, () -> ws.waitForConditions(1, null));
            rejects(NullPointerException.class, () -> ws.waitForConditions((Duration) null));
            // Rejected waits must not leave the waitset marked as busy.
            guard.setTriggerValue(true); ws.waitForConditions(0, TimeUnit.SECONDS);
            var foreign = (Condition) Proxy.newProxyInstance(OmgEntityTest.class.getClassLoader(), new Class<?>[]{Condition.class}, (proxy, method, args) -> env);
            rejects(IllegalArgumentException.class, () -> ws.attachCondition(foreign));
            rejects(IllegalArgumentException.class, () -> ws.attachCondition(null));
            rejects(UnsupportedOperationException.class, () -> ws.getConditions().clear());
        } finally { ((AutoCloseable) ws).close(); ((AutoCloseable) guard).close(); }
        for (Operation operation : List.<Operation>of(ws::waitForConditions, ws::getConditions, () -> ws.attachCondition(guard),
                () -> ws.detachCondition(guard), guard::getTriggerValue, () -> guard.setTriggerValue(true)))
            rejects(AlreadyClosedException.class, operation);
        ((AutoCloseable) ws).close();
    }
    private static void statusConditions(Entities e) {
        assert e.topic.getStatusCondition().getEnabledStatuses().equals(Set.of(InconsistentTopicStatus.class));
        assert e.writer.getStatusCondition().getEnabledStatuses().equals(Set.of(OfferedDeadlineMissedStatus.class,
            OfferedIncompatibleQosStatus.class, LivelinessLostStatus.class, PublicationMatchedStatus.class));
        assert e.reader.getStatusCondition().getEnabledStatuses().equals(Set.of(RequestedDeadlineMissedStatus.class, RequestedIncompatibleQosStatus.class,
            SampleLostStatus.class, SampleRejectedStatus.class, DataAvailableStatus.class, LivelinessChangedStatus.class, SubscriptionMatchedStatus.class));
        assert e.subscriber.getStatusCondition().getEnabledStatuses().equals(Set.of(DataOnReadersStatus.class));
        assert e.publisher.getStatusCondition().getEnabledStatuses().isEmpty();
        assert e.participant.getStatusCondition().getEnabledStatuses().isEmpty();
        for (Entity<?, ?> entity : List.of(e.topic, e.writer, e.reader, e.subscriber, e.publisher, e.participant)) {
            var condition = entity.getStatusCondition();
            assert condition == entity.getStatusCondition() && condition.getParent() == entity && condition.getEnvironment() == entity.getEnvironment();
            entity.enable();
            assert !entity.getInstanceHandle().isNil();
        }
        var condition = e.writer.getStatusCondition();
        condition.setEnabledStatuses(Set.of(LivelinessLostStatus.class));
        assert condition.getEnabledStatuses().equals(Set.of(LivelinessLostStatus.class)) && !condition.getTriggerValue();
        rejects(IllegalArgumentException.class, () -> condition.setEnabledStatuses(Set.of(DataAvailableStatus.class)));
        assert condition.getEnabledStatuses().equals(Set.of(LivelinessLostStatus.class));
        condition.setEnabledStatuses(null);
        assert condition.getEnabledStatuses().size() == 4;
    }
    private record Entities(org.omg.dds.domain.DomainParticipant participant, Topic<Message> topic, org.omg.dds.pub.Publisher publisher,
        Subscriber subscriber, org.omg.dds.pub.DataWriter<Message> writer, DataReader<Message> reader) {}

    private static void statuses(Entities e) throws Exception {
        await(() -> e.writer.getStatusChanges().contains(PublicationMatchedStatus.class) && e.reader.getStatusChanges().contains(SubscriptionMatchedStatus.class));
        var offered = e.writer.getPublicationMatchedStatus(); var requested = e.reader.getSubscriptionMatchedStatus();
        assert offered.getTotalCount() == 1 && offered.getCurrentCountChange() == 1 && offered.getLastSubscriptionHandle().equals(e.reader.getInstanceHandle());
        assert requested.getTotalCount() == 1 && requested.getCurrentCountChange() == 1 && requested.getLastPublicationHandle().equals(e.writer.getInstanceHandle());
        assert !e.writer.getStatusChanges().contains(PublicationMatchedStatus.class) : "Reading a status must reset its change";
        await(() -> e.reader.getLivelinessChangedStatus().getAliveCount() == 1);
        assert e.reader.getLivelinessChangedStatus().getLastPublicationHandle().equals(e.writer.getInstanceHandle());
        assert e.topic.getInconsistentTopicStatus().getTotalCount() == 0;
        assert e.writer.getLivelinessLostStatus().getTotalCount() == 0 && e.writer.getOfferedDeadlineMissedStatus().getTotalCount() == 0;
        assert e.writer.getOfferedIncompatibleQosStatus().getTotalCount() == 0 && e.reader.getRequestedIncompatibleQosStatus().getTotalCount() == 0;
        assert e.reader.getSampleLostStatus().getTotalCount() == 0 && e.reader.getSampleRejectedStatus().getTotalCount() == 0;
        assert e.reader.getRequestedDeadlineMissedStatus().getTotalCount() == 0;
        rejects(UnsupportedOperationException.class, () -> e.writer.getStatusChanges().clear());
    }
    @SuppressWarnings("try") // Explicit closes verify the loan while the iterator is still in its lexical scope.
    private static void iterators(Entities e) throws Exception {
        var env = e.participant.getEnvironment();
        for (int id = 1; id <= 3; id++) e.writer.write(new Message(id, "value " + id), Time.newTime(id, TimeUnit.SECONDS, env));
        e.writer.waitForAcknowledgments(Duration.newDuration(5, TimeUnit.SECONDS, env));
        rejects(UnsupportedOperationException.class, () -> e.publisher.waitForAcknowledgments(5, TimeUnit.SECONDS)); // Not implemented by the core.
        assert e.reader.getStatusChanges().contains(DataAvailableStatus.class);
        try (var samples = e.reader.read(2)) {
            assert samples.hasNext() && !samples.hasPrevious() && samples.nextIndex() == 0 && samples.previousIndex() == -1;
            var first = samples.next();
            assert samples.hasPrevious() && samples.nextIndex() == 1 && samples.previousIndex() == 0 && samples.previous() == first;
            samples.next(); samples.next(); assert !samples.hasNext();
            rejects(NoSuchElementException.class, samples::next);
            rejects(UnsupportedOperationException.class, samples::remove); rejects(UnsupportedOperationException.class, () -> samples.set(first));
            rejects(UnsupportedOperationException.class, () -> samples.add(first));
            rejects(PreconditionNotMetException.class, e.reader::close); // An open iterator is a loan.
            rejects(PreconditionNotMetException.class, e.subscriber::closeContainedEntities);
            assert first.getSourceTimestamp().getTime(TimeUnit.SECONDS) == first.getData().get_id();
            assert first.getSampleState() == SampleState.NOT_READ && first.getViewState() == ViewState.NEW && first.getInstanceState() == InstanceState.ALIVE;
            assert first.getPublicationHandle().equals(e.writer.getInstanceHandle());
            assert first.getDisposedGenerationCount() == 0 && first.getNoWritersGenerationCount() == 0 && first.getSampleRank() == 0
                && first.getGenerationRank() == 0 && first.getAbsoluteGenerationRank() == 0;
            var copy = first.clone();
            assert copy.getData().equals(first.getData()) && copy.getData() != first.getData() && copy.getInstanceHandle().equals(first.getInstanceHandle());
            samples.close(); samples.close(); // Closing twice releases one loan.
            rejects(IllegalStateException.class, samples::hasNext); rejects(IllegalStateException.class, samples::previousIndex);
            // A provider sample can be refilled in place, including with lifecycle notifications.
            assert e.reader.readNextSample(first) && first.getData().get_id() == 3 : first.getData();
            assert !e.reader.readNextSample(first) : "All samples were read";
        }
        for (int maximum : new int[]{-2, 65537}) rejects(IllegalArgumentException.class, () -> e.reader.take(maximum));
        try (var none = e.reader.read(0)) { assert !none.hasNext(); }
        rejects(IllegalArgumentException.class, () -> e.reader.read((DataReader.Selector<Message>) null));
        List<Sample<Message>> list = new ArrayList<>();
        assert e.reader.take(list) == list && list.size() == 3;
        var reused = list.get(0);
        e.writer.dispose(e.writer.lookupInstance(new Message(2, ""))); e.writer.waitForAcknowledgments(5, TimeUnit.SECONDS);
        assert e.reader.takeNextSample(reused) && reused.getData() == null && reused.getInstanceState() == InstanceState.NOT_ALIVE_DISPOSED;
        assert reused.clone().getData() == null && !e.reader.takeNextSample(reused);
        var foreign = (Sample<?>) Proxy.newProxyInstance(OmgEntityTest.class.getClassLoader(), new Class<?>[]{Sample.class}, (proxy, method, args) -> null);
        @SuppressWarnings("unchecked") var typed = (Sample<Message>) foreign;
        rejects(IllegalArgumentException.class, () -> e.reader.readNextSample(typed));
        e.reader.waitForHistoricalData(Duration.newDuration(1, TimeUnit.SECONDS, env));
    }
    private static void writerArguments(Entities e) throws Exception {
        var env = e.participant.getEnvironment();
        var nil = InstanceHandle.nilHandle(env);
        var first = e.writer.lookupInstance(new Message(1, "")); var found = InstanceHandle.nilHandle(env).modifiableCopy();
        assert e.writer.lookupInstance(found, new Message(1, "")) == found && found.equals(first) && !first.isNil();
        assert e.writer.lookupInstance(new Message(999, "")).isNil();
        e.writer.write(new Message(1, "by handle"), first); e.writer.write(new Message(1, "nil handle"), nil);
        e.writer.write(new Message(1, "handle and time"), first, 20, TimeUnit.SECONDS);
        e.writer.write(new Message(1, "handle and time"), first, Time.newTime(21, TimeUnit.SECONDS, env));
        rejects(PreconditionNotMetException.class, () -> e.writer.write(new Message(3, "other key"), first));
        rejects(IllegalArgumentException.class, () -> e.writer.write(new Message(1, "time"), -1, TimeUnit.SECONDS));
        rejects(IllegalArgumentException.class, () -> e.writer.write(new Message(1, "time"), Time.invalidTime(env)));
        rejects(NullPointerException.class, () -> e.writer.write(null));
        rejects(PreconditionNotMetException.class, () -> e.writer.dispose(first, new Message(3, "")));
        rejects(IllegalArgumentException.class, () -> e.writer.dispose(nil));
        e.writer.dispose(nil, new Message(1, ""), 30, TimeUnit.SECONDS);
        e.writer.unregisterInstance(first, new Message(1, ""), Time.newTime(31, TimeUnit.SECONDS, env));
        rejects(IllegalArgumentException.class, () -> e.writer.waitForAcknowledgments(-1, TimeUnit.SECONDS));
        for (var data : List.<Operation>of(() -> e.writer.getMatchedSubscriptionData(nil), () -> e.reader.getMatchedPublicationData(nil),
                () -> e.participant.getDiscoveredParticipantData(nil))) rejects(IllegalArgumentException.class, data);
        rejects(PreconditionNotMetException.class, () -> e.participant.getDiscoveredParticipantData(first));
    }
    private static void entities(Entities e) throws Exception {
        var env = e.participant.getEnvironment();
        assert e.participant.getDomainId() == 112 && e.participant.getEnvironment() == env;
        assert e.writer.getParent() == e.publisher && e.publisher.getParent() == e.participant && e.reader.getParent() == e.subscriber;
        assert e.writer.getTopic() == e.topic && e.writer.cast().equals(e.writer) && e.reader.cast().equals(e.reader) && e.topic.getTypeName().equals("HelloWorld::Message");
        assert e.writer.equals(e.writer) && !e.writer.equals(e.reader) && e.writer.hashCode() == e.writer.hashCode() && e.topic.toString().contains("EntityTest");
        long before = System.currentTimeMillis(); var time = Time.newTime(0, TimeUnit.SECONDS, env).modifiableCopy();
        assert e.participant.getCurrentTime(time) == time && time.getTime(TimeUnit.MILLISECONDS) >= before;
        assert e.participant.getCurrentTime().getTime(TimeUnit.MILLISECONDS) >= before;
        // Lookup returns the same proxy and retains it: every lookup needs a matching close.
        assert e.publisher.lookupDataWriter(e.topic) == e.writer; e.writer.close();
        assert e.subscriber.lookupDataReader("EntityTest").equals(e.reader); e.reader.close();
        assert e.participant.lookupTopicDescription("EntityTest").equals(e.topic); e.topic.close();
        e.writer.retain(); e.writer.close(); assert e.writer.getTopic() == e.topic;
        assert e.publisher.lookupDataWriter("absent") == null && e.participant.lookupTopicDescription("absent") == null;
        e.participant.assertLiveliness(); e.writer.assertLiveliness(); e.subscriber.notifyDataReaders();
        rejects(PreconditionNotMetException.class, e.topic::close);
        for (String name : List.of("", " ", "a\0b")) rejects(IllegalArgumentException.class, () -> e.participant.createTopic(name, Message.class));
        rejects(IllegalArgumentException.class, () -> e.participant.createTopic("NotGenerated", String.class));
        for (String name : List.of("", "a\0b")) rejects(IllegalArgumentException.class, () -> e.participant.createContentFilteredTopic(name, e.topic, "id = 1", List.of()));
        rejects(PreconditionNotMetException.class, () -> e.participant.createContentFilteredTopic("EntityTest", e.topic, "id = 1", List.of()));
        rejects(IllegalArgumentException.class, () -> e.participant.createTopic("BadListener", Message.class, e.participant.getDefaultTopicQos(), null, Set.of(DataAvailableStatus.class)));
        assert e.participant.lookupTopicDescription("BadListener") == null : "A rejected topic must be removed";
        rejects(IllegalArgumentException.class, () -> e.reader.setListener(null, Set.of(PublicationMatchedStatus.class)));
        rejects(UnsupportedOperationException.class, () -> e.writer.setQos("library", "profile"));
        rejects(UnsupportedOperationException.class, e.publisher::suspendPublications);
        try (var other = DomainParticipantFactory.getInstance(env).createParticipant(112); var publisher = other.createPublisher()) {
            rejects(IllegalArgumentException.class, () -> publisher.createDataWriter(e.topic));
            rejects(IllegalArgumentException.class, () -> other.createContentFilteredTopic("Foreign", e.topic, "id = 1", List.of()));
        }
        try (var filtered = e.participant.createContentFilteredTopic("Filtered", e.topic, "id = %0", List.of("1"))) {
            assert filtered.getFilterExpression().equals("id = %0") && filtered.getExpressionParameters().equals(List.of("1")) && filtered.getRelatedTopic() == e.topic;
            rejects(IllegalArgumentException.class, () -> filtered.setExpressionParameters(List.of()));
            assert filtered.getExpressionParameters().equals(List.of("1"));
        }
    }
    private static void builtins(Entities e) throws Exception {
        var builtin = e.participant.getBuiltinSubscriber();
        DataReader<PublicationBuiltinTopicData> reader = builtin.lookupDataReader("DCPSPublication");
        List<Sample<PublicationBuiltinTopicData>> list = new ArrayList<>();
        await(() -> reader.read(list).stream().anyMatch(s -> s.getData() != null && s.getData().getTopicName().equals("EntityTest")));
        var sample = list.get(0);
        while (reader.readNextSample(sample)) assert sample.getInstanceHandle() != null; // Refills discovery data too.
        rejects(PreconditionNotMetException.class, () -> e.subscriber.createDataReader(reader.getTopicDescription()));
        rejects(UnsupportedOperationException.class, () -> reader.createQueryCondition("topic_name = 'x'", List.of()));
    }
    private static void incompatible(Entities e) throws Exception {
        var policies = PolicyFactory.getPolicyFactory(e.participant.getEnvironment());
        try (var topic = e.participant.createTopic("Incompatible", Message.class);
             var writer = e.publisher.createDataWriter(topic, e.publisher.getDefaultDataWriterQos().withPolicy(policies.Durability().withVolatile()));
             var reader = e.subscriber.createDataReader(topic, e.subscriber.getDefaultDataReaderQos().withPolicies(policies.Durability().withTransientLocal(), policies.Reliability().withReliable()))) {
            await(() -> writer.getStatusChanges().contains(OfferedIncompatibleQosStatus.class) && reader.getStatusChanges().contains(RequestedIncompatibleQosStatus.class));
            var offered = writer.getOfferedIncompatibleQosStatus(); var requested = reader.getRequestedIncompatibleQosStatus();
            assert offered.getTotalCount() == 1 && offered.getTotalCountChange() == 1 && offered.getLastPolicyClass() == Durability.class;
            assert requested.getTotalCount() == 1 && requested.getTotalCountChange() == 1 && requested.getLastPolicyClass() == Durability.class;
            assert writer.getMatchedSubscriptions().isEmpty() && reader.getMatchedPublications().isEmpty();
        }
    }
    public static void main(String[] args) throws Exception {
        var env = ServiceEnvironment.createInstance(OmgEntityTest.class.getClassLoader());
        waitSets(env);
        var policies = PolicyFactory.getPolicyFactory(env);
        var participant = DomainParticipantFactory.getInstance(env).createParticipant(112);
        Entities entities;
        try (participant) {
            var topic = participant.createTopic("EntityTest", Message.class);
            var publisher = participant.createPublisher(); var subscriber = participant.createSubscriber();
            var writer = publisher.createDataWriter(topic, publisher.getDefaultDataWriterQos().withPolicies(policies.History().withKeepAll(),
                policies.WriterDataLifecycle().withAutDisposeUnregisteredInstances(false)));
            var reader = subscriber.createDataReader(topic, subscriber.getDefaultDataReaderQos().withPolicies(policies.History().withKeepAll(), policies.Reliability().withReliable()));
            entities = new Entities(participant, topic, publisher, subscriber, writer, reader);
            statuses(entities); statusConditions(entities); iterators(entities); writerArguments(entities);
            entities(entities); builtins(entities); incompatible(entities);
        }
        var closed = entities;
        for (Operation operation : List.<Operation>of(closed.participant::getQos, closed.writer::getTopic, closed.reader::take, () -> closed.writer.write(new Message(1, "")),
                () -> closed.writer.waitForAcknowledgments(1, TimeUnit.SECONDS), closed.topic::getName, closed.subscriber::createDataState))
            rejects(AlreadyClosedException.class, operation);
        closed.participant.close();
        System.out.println("OMG entities: waitset overloads, status snapshots, iterators, handles, lookups and argument checks passed");
    }
}
