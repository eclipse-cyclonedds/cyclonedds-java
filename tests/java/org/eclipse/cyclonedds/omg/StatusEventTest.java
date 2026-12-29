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

package org.eclipse.cyclonedds.omg;

import java.lang.reflect.Proxy;
import java.util.*;
import org.omg.dds.core.*;
import org.omg.dds.core.policy.*;
import org.omg.dds.core.status.*;
import org.omg.dds.pub.DataWriter;
import org.omg.dds.sub.*;
import org.omg.dds.topic.Topic;

/** Field order of every status and event, independent of which ones a live system happens to raise. */
public final class StatusEventTest {
    private StatusEventTest() {}
    /** Getter for each native value, in the order written by the JNI bridge. */
    private static final String[][] FIELDS = {
        {"TotalCount", "TotalCountChange"},
        {"TotalCount", "TotalCountChange", "LastInstanceHandle"},
        {"TotalCount", "TotalCountChange", "LastInstanceHandle"},
        {"TotalCount", "TotalCountChange", "LastPolicyClass"},
        {"TotalCount", "TotalCountChange", "LastPolicyClass"},
        {"TotalCount", "TotalCountChange"},
        {"TotalCount", "TotalCountChange", "LastReason", "LastInstanceHandle"},
        {}, {},
        {"TotalCount", "TotalCountChange"},
        {"AliveCount", "NotAliveCount", "AliveCountChange", "NotAliveCountChange", "LastPublicationHandle"},
        {"TotalCount", "TotalCountChange", "CurrentCount", "CurrentCountChange", "LastSubscriptionHandle"},
        {"TotalCount", "TotalCountChange", "CurrentCount", "CurrentCountChange", "LastPublicationHandle"},
    };
    private static final Class<?>[] SOURCES = {Topic.class, DataWriter.class, DataReader.class, DataWriter.class, DataReader.class,
        DataReader.class, DataReader.class, Subscriber.class, DataReader.class, DataWriter.class, DataReader.class, DataWriter.class, DataReader.class};
    /** Policy IDs from the DDS specification, starting at 1. Cyclone's own property policy (23) has no OMG class. */
    private static final Class<?>[] POLICIES = {UserData.class, Durability.class, Presentation.class, Deadline.class, LatencyBudget.class,
        Ownership.class, OwnershipStrength.class, Liveliness.class, TimeBasedFilter.class, Partition.class, Reliability.class,
        DestinationOrder.class, History.class, ResourceLimits.class, EntityFactory.class, WriterDataLifecycle.class,
        ReaderDataLifecycle.class, TopicData.class, GroupData.class, TransportPriority.class, Lifespan.class, DurabilityService.class,
        null, TypeConsistencyEnforcement.class, DataRepresentation.class};

    private static void rejects(Class<? extends Throwable> type, Runnable action) {
        try { action.run(); } catch (Throwable error) { if (type.isInstance(error)) return; throw new AssertionError(error); }
        throw new AssertionError("Expected " + type.getName());
    }
    public static void main(String[] args) throws Exception {
        var env = ServiceEnvironment.createInstance(StatusEventTest.class.getClassLoader());
        for (int kind = 0; kind < FIELDS.length; kind++) {
            Class<?> api = Conditions.STATUS_TYPES.get(kind);
            long[] values = new long[FIELDS[kind].length];
            for (int i = 0; i < values.length; i++) values[i] = FIELDS[kind][i].equals("LastReason") ? 2 : 11 + i;
            Status status = StatusValues.create(env, kind, values);
            assert api.isInstance(status) && status.getEnvironment() == env : api;
            long[] original = values.clone();
            Arrays.fill(values, 0); // A status is a snapshot.
            for (int i = 0; i < original.length; i++) {
                Object actual = api.getMethod("get" + FIELDS[kind][i]).invoke(status);
                Object expected = switch (FIELDS[kind][i]) {
                    case "LastPolicyClass" -> POLICIES[(int) original[i] - 1];
                    case "LastReason" -> SampleRejectedStatus.Kind.REJECTED_BY_SAMPLES_LIMIT;
                    default -> FIELDS[kind][i].endsWith("Handle") ? new Values.Handle(env, original[i]).immutableCopy() : (Object) (int) original[i];
                };
                assert expected.equals(actual) : api.getSimpleName() + "." + FIELDS[kind][i] + " = " + actual + ", expected " + expected;
            }
            Object source = Proxy.newProxyInstance(StatusEventTest.class.getClassLoader(), new Class<?>[]{SOURCES[kind]}, (proxy, method, arguments) -> {
                if (method.getName().equals("getEnvironment")) return env;
                throw new AssertionError(method);
            });
            var event = Events.create(kind, source, status);
            String name = api.getSimpleName().replace("Status", "Event");
            Class<?> eventType = Class.forName("org.omg.dds.core.event." + name);
            assert eventType.isInstance(event) : name;
            var copy = event.clone();
            for (var candidate : List.of(event, copy))
                assert candidate.getSource() == source && eventType.getMethod("getStatus").invoke(candidate) == status && candidate.getEnvironment() == env : name;
            assert copy != event && copy.getClass() == event.getClass();
        }
        for (int kind : new int[]{3, 4}) {
            for (int id = 0; id <= POLICIES.length + 1; id++) {
                var status = StatusValues.create(env, kind, new long[]{1, 1, id});
                Class<?> expected = id == 0 || id > POLICIES.length ? null : POLICIES[id - 1];
                Class<?> actual = status instanceof OfferedIncompatibleQosStatus offered ? offered.getLastPolicyClass()
                    : ((RequestedIncompatibleQosStatus) status).getLastPolicyClass();
                assert actual == expected : "Policy " + id + " is " + actual;
            }
        }
        rejects(UnsupportedOperationException.class, () -> ((OfferedIncompatibleQosStatus) StatusValues.create(env, 3, new long[3])).getPolicies());
        rejects(UnsupportedOperationException.class, () -> ((RequestedIncompatibleQosStatus) StatusValues.create(env, 4, new long[3])).getPolicies());
        for (int kind : new int[]{-1, 13}) {
            rejects(IllegalArgumentException.class, () -> StatusValues.create(env, kind, new long[5]));
            rejects(IllegalArgumentException.class, () -> Events.create(kind, env, null));
        }
        var reasons = SampleRejectedStatus.Kind.values();
        for (int i = 0; i < reasons.length; i++)
            assert ((SampleRejectedStatus) StatusValues.create(env, 6, new long[]{0, 0, i, 0})).getLastReason() == reasons[i];
        assert List.of(reasons).equals(List.of(SampleRejectedStatus.Kind.NOT_REJECTED, SampleRejectedStatus.Kind.REJECTED_BY_INSTANCES_LIMIT,
            SampleRejectedStatus.Kind.REJECTED_BY_SAMPLES_LIMIT, SampleRejectedStatus.Kind.REJECTED_BY_SAMPLES_PER_INSTANCE_LIMIT));

        // Every documented native return code maps to its OMG exception and keeps the environment and cause.
        Map<Integer, Class<? extends Throwable>> errors = Map.ofEntries(
            Map.entry(-1, DDSException.class), Map.entry(-2, UnsupportedOperationException.class), Map.entry(-3, IllegalArgumentException.class),
            Map.entry(-4, PreconditionNotMetException.class), Map.entry(-5, OutOfResourcesException.class), Map.entry(-6, NotEnabledException.class),
            Map.entry(-7, ImmutablePolicyException.class), Map.entry(-8, InconsistentPolicyException.class), Map.entry(-9, AlreadyClosedException.class),
            Map.entry(-10, java.util.concurrent.TimeoutException.class), Map.entry(-12, IllegalOperationException.class));
        for (var entry : errors.entrySet()) {
            var error = new org.eclipse.cyclonedds.core.DdsException("operation", entry.getKey(), "reason");
            Throwable mapped = Errors.map(env, error);
            assert entry.getValue().isInstance(mapped) : entry.getKey() + " -> " + mapped;
            if (mapped instanceof DDSObject object) assert object.getEnvironment() == env : mapped;
            RuntimeException unchecked = Errors.unchecked(env, error);
            assert mapped instanceof RuntimeException ? unchecked.getClass() == mapped.getClass() : unchecked.getCause().getClass() == mapped.getClass();
        }
        System.out.println("Statuses, events, policy IDs and error mapping passed");
    }
}
