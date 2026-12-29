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

/* Compare the byte-oriented type support with the core's own implementation. */
#include <stdio.h>
#include <string.h>
#include "dds/dds.h"
#include "dds/ddsi/ddsi_keyhash.h"
#include "dds/ddsi/ddsi_serdata.h"
#include "typesupport.h"
#include "KeyHash.h"

static int failures;
#define EXPECT(expression, name, encoding) do { if (!(expression)) { \
  fprintf(stderr, "%s %s: line %d: %s\n", name, encoding, __LINE__, #expression); failures++; } } while (0)

static void print_hash(const char *label, const struct ddsi_keyhash *hash) {
  fprintf(stderr, "  %s", label);
  for (size_t i = 0; i < 16; i++) fprintf(stderr, " %02x", hash->value[i]);
  fputc('\n', stderr);
}

static void compare(dds_entity_t participant, const dds_topic_descriptor_t *desc, const char *name,
    const void *sample, bool keyed, bool reversible, dds_data_representation_id_t representation) {
  const char *encoding = representation == DDS_DATA_REPRESENTATION_XCDR1 ? "XCDR1" : "XCDR2";
  char java_name[64];
  (void) snprintf(java_name, sizeof(java_name), "Java%s", name);
  dds_entity_t core_topic = dds_create_topic(participant, desc, name, NULL, NULL);
  dds_entity_t java_topic = java_create_topic(participant, java_name, desc->m_typename, keyed, 5,
      desc->type_information.data, desc->type_information.sz, desc->type_mapping.data, desc->type_mapping.sz, NULL);
  dds_qos_t *qos = dds_create_qos();
  dds_qset_data_representation(qos, 1, &representation);
  /* A writer's type carries the representation that it serializes. */
  dds_entity_t writer = dds_create_writer(participant, core_topic, qos, NULL);
  dds_delete_qos(qos);
  EXPECT(core_topic > 0 && java_topic > 0 && writer > 0, name, encoding);
  if (core_topic <= 0 || java_topic <= 0 || writer <= 0) return;
  const struct ddsi_sertype *core_type, *java_type;
  EXPECT(dds_get_entity_sertype(writer, &core_type) == 0 && dds_get_entity_sertype(java_topic, &java_type) == 0, name, encoding);

  struct ddsi_serdata *core = ddsi_serdata_from_sample(core_type, SDK_DATA, sample);
  EXPECT(core != NULL, name, encoding);
  if (!core) return;
  uint32_t size = ddsi_serdata_size(core);
  ddsrt_iovec_t wire;
  struct ddsi_serdata *lease = ddsi_serdata_to_ser_ref(core, 0, size, &wire);
  struct ddsi_serdata *java = ddsi_serdata_from_ser_iov(java_type, SDK_DATA, 1, &wire, size);
  EXPECT(java != NULL, name, encoding);
  if (java) {
    EXPECT(ddsi_serdata_size(java) == size, name, encoding);
    for (int md5 = 0; md5 < 2; md5++) {
      struct ddsi_keyhash expected, actual;
      memset(&expected, 0, sizeof(expected)); memset(&actual, 0xff, sizeof(actual));
      if (keyed) ddsi_serdata_get_keyhash(core, &expected, md5 != 0);
      ddsi_serdata_get_keyhash(java, &actual, md5 != 0);
      if (memcmp(&expected, &actual, sizeof(expected)) != 0) {
        fprintf(stderr, "%s %s: key hash differs%s\n", name, encoding, md5 ? " (forced MD5)" : "");
        print_hash("core", &expected); print_hash("java", &actual); failures++;
      }
    }
    /* A lifecycle message may carry only a key hash. It must identify the same instance. */
    if (keyed && representation == DDS_DATA_REPRESENTATION_XCDR2) {
      struct ddsi_keyhash hash;
      ddsi_serdata_get_keyhash(core, &hash, false);
      struct ddsi_serdata *key = ddsi_serdata_from_keyhash(java_type, &hash);
      if ((key != NULL) != reversible) { fprintf(stderr, "%s: key hash %s\n", name, reversible ? "was not reversed" : "was reversed unexpectedly"); failures++; }
      if (key) {
        EXPECT(key->kind == SDK_KEY && java->ops->eqkey(java, key) && java->hash == key->hash, name, encoding);
        ddsi_serdata_unref(key);
      }
    }
    char text[128];
    size_t length = ddsi_serdata_print(java, text, sizeof(text));
    EXPECT(length < sizeof(text) && strstr(text, desc->m_typename) && strstr(text, "CDR bytes"), name, encoding);

    /* The loan path asks for the payload without its encapsulation header. */
    struct java_sample raw = {.bytes = wire.iov_base, .size = size, .kind = SDK_DATA};
    size_t payload = 0; uint16_t identifier = 0;
    unsigned char output[128];
    EXPECT(ddsi_sertype_get_serialized_size(java_type, SDK_DATA, &raw, &payload, &identifier) == DDS_RETCODE_OK, name, encoding);
    EXPECT(payload == size - 4 && memcmp(&identifier, wire.iov_base, 2) == 0 && payload <= sizeof(output), name, encoding);
    EXPECT(ddsi_sertype_serialize_into(java_type, SDK_DATA, &raw, output, payload), name, encoding);
    EXPECT(memcmp(output, (const unsigned char *) wire.iov_base + 4, payload) == 0, name, encoding);
    EXPECT(!ddsi_sertype_serialize_into(java_type, SDK_DATA, &raw, output, payload - 1), name, encoding);
    raw.size = 3;
    EXPECT(ddsi_sertype_get_serialized_size(java_type, SDK_DATA, &raw, &payload, &identifier) == DDS_RETCODE_BAD_PARAMETER, name, encoding);
    EXPECT(!ddsi_sertype_serialize_into(java_type, SDK_DATA, &raw, output, sizeof(output)), name, encoding);
    ddsi_serdata_unref(java);
  }
  ddsi_serdata_to_ser_unref(lease, &wire);
  ddsi_serdata_unref(core);
  (void) dds_delete(writer); (void) dds_delete(java_topic); (void) dds_delete(core_topic);
}

/* Reversible: a received key hash must be turned back into the same key. */
#define XCDR2_ONLY(type, keyed, reversible, ...) do { KeyHash_##type sample = __VA_ARGS__; \
  compare(participant, &KeyHash_##type##_desc, #type, &sample, keyed, reversible, DDS_DATA_REPRESENTATION_XCDR2); } while (0)
#define BOTH(type, keyed, reversible, ...) do { KeyHash_##type sample = __VA_ARGS__; \
  compare(participant, &KeyHash_##type##_desc, #type, &sample, keyed, reversible, DDS_DATA_REPRESENTATION_XCDR1); \
  compare(participant, &KeyHash_##type##_desc, #type, &sample, keyed, reversible, DDS_DATA_REPRESENTATION_XCDR2); } while (0)

int main(void) {
  dds_entity_t participant = dds_create_participant(111, NULL, NULL);
  if (participant < 0) { fprintf(stderr, "participant: %s\n", dds_strretcode(participant)); return 1; }
  BOTH(Small, true, true, {0x01020304, 9});
  BOTH(Padded, true, true, {0x01020304, 0x1112131415161718, 9});
  BOTH(Boundary, true, true, {0x01020304, 0x1112131415161718, 0x21222324, 9});
  BOTH(Exact, true, true, {0x0102030405060708, 0x1112131415161718, 9});
  BOTH(Large, true, false, {0x0102030405060708, 0x1112131415161718, 0x21222324, 9});
  BOTH(ShortText, true, true, {"abc", 9});
  BOTH(Text, true, false, {"a key without a bound", 9});
  BOTH(Mixed, true, true, {1, 0x0203, 0x04050607, 8, 9});
  BOTH(Appendable, true, true, {0x01020304, 0x05060708, 9});
  /* Key values that would also pass for an XCDR2 delimiter or member header. */
  BOTH(Appendable, true, true, {8, 5, 9});
  BOTH(Appendable, true, true, {4, 0, 9});
  BOTH(AppendableSmall, true, true, {4, 9});
  BOTH(AppendableWide, true, true, {1, 2, 3, 4, 9});
  BOTH(AppendablePadded, true, true, {0x01020304, 0x1112131415161718, 9});
  BOTH(AppendablePadded, true, true, {12, 0x0000000500000006, 9});
  BOTH(AppendablePadded, true, true, {0, 0, 9});
  BOTH(AppendableBoundary, true, true, {0x01020304, 0x1112131415161718, 0x21222324, 9});
  BOTH(AppendableLeading, true, true, {0x1112131415161718, 0x01020304, 9});
  BOTH(AppendableExact, true, true, {0x1112131415161718, 1.5, 9});
  BOTH(AppendableTrailing, true, true, {0x01020304, 5, 0x1112131415161718, 9});
  /* Nested delimiters and the member headers of mutable key samples are not reconstructed: reject instead of guessing. */
  XCDR2_ONLY(AppendableNested, true, false, {7, {0x1112131415161718}, 9});
  XCDR2_ONLY(AppendableNested, true, false, {8, {5}, 9});
  BOTH(Mutable, true, false, {0x01020304, 0x05060708, 0x090a0b0c, 0x0d0e0f10, 9});
  BOTH(MutableSmall, true, false, {0x01020304, 9});
  BOTH(MutableSmall, true, false, {0, 9});
  BOTH(MutableText, true, false, {"mutable", 9});
  BOTH(Keyless, false, false, {9});
  (void) dds_delete(participant);
  if (failures) { fprintf(stderr, "%d key-hash checks failed\n", failures); return 1; }
  puts("Key hashes, checked key-hash reversal and serialized loans passed");
  return 0;
}
