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
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.omg.dds.core.*;
import org.omg.dds.domain.DomainParticipantFactory;
import org.omg.dds.sub.*;
import org.omg.dds.topic.*;

/** The ways to read a built-in topic reader that application readers have too, without another process. */
public final class OmgDiscoveryReadTest {
    private OmgDiscoveryReadTest() {}
    private static void await(BooleanSupplier predicate) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!predicate.getAsBoolean()) {
            if (System.nanoTime() > deadline) throw new AssertionError("Discovery timed out");
            Thread.sleep(5);
        }
    }
    private static void rejects(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Expected an IllegalArgumentException");
    }
    public static void main(String[] args) throws Exception {
        var env = ServiceEnvironment.createInstance(OmgDiscoveryReadTest.class.getClassLoader());
        try (var participant = DomainParticipantFactory.getInstance(env).createParticipant(98);
             var topic = participant.createTopic("DiscoveryRead", Message.class);
             var publisher = participant.createPublisher(); var subscriber = participant.createSubscriber();
             var reader = subscriber.createDataReader(topic);
             var first = publisher.createDataWriter(topic); var second = publisher.createDataWriter(topic)) {
            var builtin = participant.getBuiltinSubscriber();
            try (DataReader<PublicationBuiltinTopicData> publications = builtin.lookupDataReader("DCPSPublication");
                 DataReader<SubscriptionBuiltinTopicData> subscriptions = builtin.lookupDataReader("DCPSSubscription")) {
                await(() -> reader.getMatchedPublications().size() == 2);
                var handles = List.of(first.getInstanceHandle(), second.getInstanceHandle());
                assert reader.getMatchedPublications().containsAll(handles);

                // The key of an instance is available before any of its samples was read.
                for (int i = 0; i < 2; i++) {
                    var expected = reader.getMatchedPublicationData(handles.get(i)).getKey();
                    var holder = reader.getMatchedPublicationData(handles.get(1 - i)).clone();
                    assert !holder.getKey().equals(expected);
                    assert publications.getKeyValue(holder, handles.get(i)) == holder && holder.getKey().equals(expected);
                }
                rejects(() -> publications.getKeyValue(reader.getMatchedPublicationData(handles.get(0)).clone(), InstanceHandle.nilHandle(env)));
                rejects(() -> publications.getKeyValue(reader.getMatchedPublicationData(handles.get(0)).clone(), subscriber.getInstanceHandle()));

                // Each sample is returned once, in the same holder.
                var sample = publications.select().maxSamples(1).read(null).get(0);
                var seen = new HashSet<BuiltinTopicKey>(Set.of(sample.getData().getKey()));
                while (publications.readNextSample(sample)) {
                    assert sample.getSampleState() == SampleState.NOT_READ && sample.getInstanceState() == InstanceState.ALIVE;
                    assert publications.lookupInstance(sample.getData()).equals(sample.getInstanceHandle());
                    assert seen.add(sample.getData().getKey()) : "The same sample was read twice";
                }
                for (var handle : handles) assert seen.contains(reader.getMatchedPublicationData(handle).getKey());
                var unchanged = sample.getInstanceHandle();
                assert !publications.takeNextSample(sample) && sample.getInstanceHandle().equals(unchanged) : "Read samples are excluded";
                var other = subscriptions.select().maxSamples(1).read(null).get(0);
                @SuppressWarnings({"unchecked", "rawtypes"}) Sample<PublicationBuiltinTopicData> foreign = (Sample) other;
                rejects(() -> publications.readNextSample(foreign));

                // Taking removes the sample, and a closed writer gives one without data.
                var third = publisher.createDataWriter(topic);
                var added = third.getInstanceHandle();
                await(() -> publications.takeNextSample(sample));
                assert sample.getInstanceHandle().equals(added) && sample.getData().getTopicName().equals("DiscoveryRead");
                var key = sample.getData().getKey();
                assert publications.select().instance(added).read(null).isEmpty() : "The sample was not taken";
                var holder = sample.getData().clone();
                third.close();
                await(() -> publications.takeNextSample(sample));
                assert sample.getData() == null && sample.getInstanceHandle().equals(added) && sample.getInstanceState() != InstanceState.ALIVE;
                assert publications.getKeyValue(holder, added).getKey().equals(key);

                // A list that is longer than the result is shortened, and its samples are used again.
                int available = publications.select().read(null).size();
                assert available == seen.size();
                var list = new ArrayList<Sample<PublicationBuiltinTopicData>>(Collections.nCopies(available + 2, null));
                list.set(0, sample);
                assert publications.read(list, publications.select()) == list && list.size() == available;
                assert list.get(0) == sample && seen.contains(sample.getData().getKey());
                assert publications.take(list, publications.select()).size() == available;
                assert publications.take(list, publications.select()).isEmpty();
            }
        }
        System.out.println("Discovery readers: keys of unread instances, next samples and reused lists passed");
    }
}
