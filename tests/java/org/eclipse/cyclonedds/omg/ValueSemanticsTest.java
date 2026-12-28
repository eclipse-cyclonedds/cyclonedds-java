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

import java.io.*;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.omg.dds.core.*;
import org.omg.dds.core.policy.*;
import org.omg.dds.domain.*;
import org.omg.dds.pub.*;
import org.omg.dds.sub.*;
import org.omg.dds.topic.*;

/** Value semantics of policies, QoS objects, discovery snapshots, times and handles, without DDS entities. */
public final class ValueSemanticsTest {
    private ValueSemanticsTest() {}
    private interface Operation { void run() throws Exception; }
    private static ServiceEnvironment env;
    private static PolicyFactory policies;

    private static void rejects(Class<? extends Throwable> type, Operation operation) {
        try { operation.run(); } catch (Throwable error) { if (type.isInstance(error)) return; throw new AssertionError(error); }
        throw new AssertionError("Expected " + type.getName());
    }
    private static <T> T serialized(T value) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var output = new ObjectOutputStream(bytes)) { output.writeObject(value); }
        try (var input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            @SuppressWarnings("unchecked") T copy = (T) input.readObject(); return copy;
        }
    }
    private static <T extends Comparable<T>> void ordered(T weaker, T stronger) {
        assert weaker.compareTo(stronger) < 0 && stronger.compareTo(weaker) > 0 && weaker.compareTo(weaker) == 0 : weaker + " < " + stronger;
        assert !weaker.equals(stronger) && !stronger.equals(weaker);
    }
    private static void equality() throws Exception {
        int count = 0;
        for (var method : PolicyFactory.class.getMethods()) {
            if (method.getParameterCount() != 0 || Modifier.isStatic(method.getModifiers()) || !QosPolicy.class.isAssignableFrom(method.getReturnType())) continue;
            var first = (QosPolicy) method.invoke(policies); var second = (QosPolicy) method.invoke(policies);
            assert first.equals(second) && first.hashCode() == second.hashCode() && first.getEnvironment() == env : method;
            assert !first.equals(null) && !first.equals("policy") : method;
            var copy = serialized(first);
            assert copy.equals(first) && first.equals(copy) : method + " changed by serialization";
            count++;
        }
        assert count == 22 : count;
        for (Class<?> type : List.of(DomainParticipantFactoryQos.class, DomainParticipantQos.class, TopicQos.class, PublisherQos.class, SubscriberQos.class, DataWriterQos.class, DataReaderQos.class)) {
            var qos = (EntityQos<?>) Policies.defaults(env, type, false);
            assert qos.equals(Policies.defaults(env, type, false)) && qos.hashCode() == Policies.defaults(env, type, false).hashCode() && qos.toString().startsWith(type.getSimpleName());
            assert serialized(qos).equals(qos) && qos.getPolicyFactory() == policies && !qos.isEmpty() && qos.keySet().size() == qos.size();
            rejects(UnsupportedOperationException.class, qos::clear);
            rejects(IllegalArgumentException.class, () -> Policies.requireOwned(env, serialized(qos))); // Detached copies have no provider.
        }
    }
    private static void ordering() {
        var presentation = Policies.defaults(env, PublisherQos.class, false).getPresentation(); // Not offered by the policy factory.
        ordered(policies.Reliability().withBestEffort(), policies.Reliability().withReliable());
        ordered(policies.Durability().withVolatile(), policies.Durability().withTransientLocal());
        ordered(policies.Deadline(), policies.Deadline().withPeriod(1, TimeUnit.SECONDS)); // A shorter period is the stronger offer.
        ordered(policies.Deadline().withPeriod(2, TimeUnit.SECONDS), policies.Deadline().withPeriod(1, TimeUnit.SECONDS));
        ordered(policies.LatencyBudget().withDuration(2, TimeUnit.SECONDS), policies.LatencyBudget().withDuration(1, TimeUnit.SECONDS));
        ordered(policies.Liveliness().withAutomatic().withLeaseDuration(1, TimeUnit.SECONDS), policies.Liveliness().withManualByParticipant().withLeaseDuration(2, TimeUnit.SECONDS));
        ordered(policies.Liveliness().withManualByTopic().withLeaseDuration(2, TimeUnit.SECONDS), policies.Liveliness().withManualByTopic().withLeaseDuration(1, TimeUnit.SECONDS));
        ordered(policies.DestinationOrder().withReceptionTimestamp(), policies.DestinationOrder().withSourceTimestamp());
        ordered(presentation.withInstance(), presentation.withTopic());
        ordered(presentation.withTopic(), presentation.withGroup());
        ordered(presentation, presentation.withCoherentAccess(true));
        ordered(presentation, presentation.withOrderedAccess(true));
        ordered(policies.Ownership().withShared(), policies.Ownership().withExclusive());
        var one = policies.Representation().withValue(List.of((short) 0)); var both = policies.Representation().withValue(new short[]{0, 2});
        ordered(one, both); ordered(both, policies.Representation().withValue(List.of((short) 2)));
        assert one.requestedOfferedContract().compareTo(both) == 0;
        for (var contract : List.of(policies.Durability().requestedOfferedContract(), policies.Reliability().requestedOfferedContract())) assert contract != null;
    }
    private static void validation() {
        rejects(IllegalArgumentException.class, () -> policies.History().withKeepLast(0));
        assert policies.History().withKeepAll().withDepth(7).getDepth() == 7 && !policies.History().withKeepAll().equals(policies.History());
        rejects(IllegalArgumentException.class, () -> policies.ResourceLimits().withMaxSamples(0));
        rejects(IllegalArgumentException.class, () -> policies.ResourceLimits().withMaxInstances(-2));
        assert policies.ResourceLimits().withMaxSamples(3).withMaxSamples(ResourceLimits.LENGTH_UNLIMITED).equals(policies.ResourceLimits());
        rejects(IllegalArgumentException.class, () -> policies.DurabilityService().withHistoryDepth(0));
        rejects(IllegalArgumentException.class, () -> policies.DurabilityService().withMaxSamples(0));
        rejects(IllegalArgumentException.class, () -> policies.Deadline().withPeriod(-1, TimeUnit.SECONDS));
        rejects(NullPointerException.class, () -> policies.Deadline().withPeriod(null));
        rejects(IllegalArgumentException.class, () -> policies.Representation().withValue(List.of()));
        rejects(IllegalArgumentException.class, () -> policies.Partition().withName(Set.of("a\0b")));
        rejects(UnsupportedOperationException.class, () -> policies.Durability().withKind(Durability.Kind.PERSISTENT));
        rejects(UnsupportedOperationException.class, () -> policies.Durability().withKind(Durability.Kind.TRANSIENT));
        var other = ServiceEnvironment.createInstance(ValueSemanticsTest.class.getClassLoader());
        assert other != env;
        rejects(IllegalArgumentException.class, () -> policies.Deadline().withPeriod(Duration.newDuration(1, TimeUnit.SECONDS, other)));
        rejects(IllegalArgumentException.class, () -> policies.Reliability().withMaxBlockingTime(Duration.newDuration(1, TimeUnit.SECONDS, other)));
        var writer = Policies.defaults(env, DataWriterQos.class, true);
        rejects(IllegalArgumentException.class, () -> writer.withPolicy(PolicyFactory.getPolicyFactory(other).Deadline()));
        @SuppressWarnings({"unchecked", "rawtypes"}) Operation inapplicable = () -> ((EntityQos) writer).withPolicy(policies.Partition());
        rejects(UnsupportedOperationException.class, inapplicable);
        byte[] bytes = {1, 2, 3, 4};
        var user = policies.UserData().withValue(bytes, 1, 2); bytes[1] = 9;
        assert Arrays.equals(user.getValue(), new byte[]{2, 3}) && user.equals(policies.UserData().withValue(new byte[]{2, 3}, 0, 2)) && !user.equals(policies.UserData());
        rejects(IndexOutOfBoundsException.class, () -> policies.UserData().withValue(bytes, 3, 2));
        user.getValue()[0] = 7; assert user.getValue()[0] == 2 : "Policies must not expose their arrays";
        for (EntityQos<?> qos : List.of(
                Policies.defaults(env, DataReaderQos.class, false).withPolicy(policies.ReaderDataLifecycle().withAutoPurgeNoWriterSamplesDelay(1, TimeUnit.SECONDS)),
                Policies.defaults(env, DataReaderQos.class, false).withPolicy(policies.TypeConsistency().withDeclaredTypeConsistency()),
                Policies.defaults(env, DataReaderQos.class, false).withPolicy(policies.TypeConsistency().withExactNameTypeConsistency()),
                Policies.defaults(env, PublisherQos.class, false).withPolicy(policies.EntityFactory().withAutoEnableCreatedEntities(false))))
            rejects(UnsupportedOperationException.class, () -> Policies.validate(qos));
        rejects(IllegalArgumentException.class, () -> Policies.validate(writer.withPolicy(policies.Representation().withValue(List.of((short) 1)))));
        rejects(IllegalArgumentException.class, () -> Policies.validate(writer.withPolicy(policies.Representation().withValue(List.of((short) 0, (short) 2)))));
    }
    private static void discovery() throws Exception {
        for (int kind = 1; kind <= Discovery.TYPES.size(); kind++) {
            var api = Discovery.TYPES.get(kind - 1);
            var first = Discovery.withKey(env, kind, new int[]{1, 2, 3, 4}); var empty = Discovery.empty(env, kind);
            assert api.isInstance(first) && Discovery.isData(first) && !first.equals(empty) && !first.equals(null) && !first.equals("data") && first.toString().contains(api.getSimpleName());
            assert empty.equals(Discovery.empty(env, kind)) && empty.hashCode() == Discovery.empty(env, kind).hashCode();
            assert ((DDSObject) first).getEnvironment() == env && Arrays.equals(Discovery.key(first), new int[]{1, 2, 3, 4});
            var copy = Discovery.copy(first); assert copy.equals(first) && copy != first;
            api.getMethod("copyFrom", api).invoke(empty, first); assert empty.equals(first) && first.equals(empty);
            assert serialized(first).equals(first);
            for (var getter : api.getMethods()) if (QosPolicy.class.isAssignableFrom(getter.getReturnType())) assert getter.invoke(first) != null : getter;
            var holder = Discovery.empty(env, kind); assert Discovery.copyKey(holder, first) == holder && Discovery.key(holder)[3] == 4;
            var mismatched = Discovery.empty(env, kind % 4 + 1); rejects(IllegalArgumentException.class, () -> Discovery.copyKey(mismatched, first));
            rejects(IllegalArgumentException.class, () -> Discovery.copyKey("foreign", first));
            assert !first.equals(mismatched);
        }
        var key = ((ParticipantBuiltinTopicData) Discovery.withKey(env, 1, new int[]{5, 6, 7, 8})).getKey();
        var other = ((ParticipantBuiltinTopicData) Discovery.empty(env, 1)).getKey();
        assert key.getEnvironment() == env && !key.equals(other) && !key.equals("key") && key.toString().contains("8");
        other.copyFrom(key); assert other.equals(key) && other.hashCode() == key.hashCode();
        key.getValue()[0] = 0; assert key.getValue()[0] == 5;
        rejects(IllegalArgumentException.class, () -> Discovery.key("foreign")); rejects(IllegalArgumentException.class, () -> Discovery.policy("foreign", UserData.class));
    }
    private static void values() throws Exception {
        var time = Time.newTime(1500, TimeUnit.MILLISECONDS, env); var frozen = time.modifiableCopy().immutableCopy();
        for (var value : List.of(time, frozen)) {
            assert value.getEnvironment() == env && value.isValid() && value.getTime(TimeUnit.SECONDS) == 1 && value.getRemainder(TimeUnit.SECONDS, TimeUnit.MILLISECONDS) == 500;
            assert value.equals(frozen) && value.hashCode() == frozen.hashCode() && !value.equals("time") && serialized(value).equals(value);
        }
        var changed = frozen.modifiableCopy(); changed.add(500, TimeUnit.MILLISECONDS);
        assert frozen.compareTo(changed) < 0 && frozen.getTime(TimeUnit.MILLISECONDS) == 1500 && !frozen.equals(changed);
        changed.copyFrom(frozen); assert changed.equals(frozen);
        var invalid = Time.invalidTime(env);
        assert !invalid.isValid() && invalid.getTime(TimeUnit.SECONDS) == -1 && invalid.getRemainder(TimeUnit.SECONDS, TimeUnit.NANOSECONDS) == 0;
        changed.setTime(-5, TimeUnit.SECONDS); assert !changed.isValid() && changed.equals(invalid);
        rejects(IllegalArgumentException.class, () -> changed.add(1, TimeUnit.SECONDS));
        var duration = Duration.newDuration(3, TimeUnit.SECONDS, env);
        assert serialized(duration).equals(duration) && !duration.equals("duration") && duration.getEnvironment() == env;
        var handle = new Values.Handle(env, -1); var small = new Values.Handle(env, 1).immutableCopy();
        assert small.compareTo(handle) < 0 && handle.compareTo(small) > 0 : "Handles are unsigned";
        assert small.modifiableCopy().equals(small) && small.hashCode() == small.modifiableCopy().hashCode() && small.getEnvironment() == env && !small.isNil() && !small.equals("handle");
        handle.copyFrom(small); assert handle.equals(small);
    }
    private static void environment() {
        var spi = env.getSPI();
        assert spi.allStatusKinds().size() == Conditions.STATUS_TYPES.size() && spi.allStatusKinds().containsAll(Conditions.STATUS_TYPES) && spi.noStatusKinds().isEmpty();
        for (Operation operation : List.<Operation>of(spi::getTypeFactory, spi::getDynamicDataFactory, spi::newKeyedString, spi::newKeyedBytes)) rejects(UnsupportedOperationException.class, operation);
        assert new CycloneServiceEnvironment(Map.of()).getSPI() != spi && new CycloneServiceEnvironment(null).getSPI() != null;
        rejects(IllegalArgumentException.class, () -> new CycloneServiceEnvironment(Map.of("key", "value")));
        var support = spi.newTypeSupport(HelloWorld.Message.class, "Registered");
        assert support.getTypeName().equals("Registered") && support.getType() == HelloWorld.Message.class && support.newData().equals(new HelloWorld.Message()) && support.getEnvironment() == env;
        assert spi.newTypeSupport(HelloWorld.Message.class, null).getTypeName().equals("HelloWorld::Message");
        for (String name : List.of(" ", "a\0b")) rejects(IllegalArgumentException.class, () -> spi.newTypeSupport(HelloWorld.Message.class, name));
        rejects(IllegalArgumentException.class, () -> spi.newTypeSupport(String.class, null));
        for (int kind = 1; kind <= 4; kind++) {
            var builtin = new CycloneTypeSupport<>(env, kind);
            assert Discovery.isData(builtin.newData()) && builtin.getTypeName().startsWith("DDS::");
            rejects(UnsupportedOperationException.class, builtin::binding); rejects(UnsupportedOperationException.class, () -> builtin.codec().read(null));
        }
        var factory = DomainParticipantFactory.getInstance(env);
        rejects(IllegalArgumentException.class, () -> factory.createParticipant(-1));
        assert factory.getEnvironment() == env && factory.lookupParticipant(115) == null;
        factory.setQos(factory.getQos()); factory.setDefaultParticipantQos(factory.getDefaultParticipantQos());
        rejects(IllegalArgumentException.class, () -> factory.setDefaultParticipantQos(null));
    }
    public static void main(String[] args) throws Exception {
        env = ServiceEnvironment.createInstance(ValueSemanticsTest.class.getClassLoader());
        policies = PolicyFactory.getPolicyFactory(env);
        equality(); ordering(); validation(); discovery(); values(); environment();
        System.out.println("Policies, QoS, discovery snapshots, times and handles: equality, ordering, validation and serialization passed");
    }
}
