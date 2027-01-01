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

#ifndef CYCLONEDDS_JAVA_TYPESUPPORT_H
#define CYCLONEDDS_JAVA_TYPESUPPORT_H
#include "dds/dds.h"
#include "dds/ddsi/ddsi_sertype.h"
struct java_sample {
  unsigned char *bytes;
  uint32_t size;
  enum ddsi_serdata_kind kind;
};
/* Copies language-neutral XTypes blobs; ownership then belongs to the DDS type. */
dds_entity_t java_create_topic(dds_entity_t participant, const char *topic_name,
    const char *type_name, bool has_key, uint32_t representations, const unsigned char *info, uint32_t info_size,
    const unsigned char *map, uint32_t map_size, const dds_qos_t *qos);
/* Whether the bytes are a key of this type. A handle can belong to an instance of another one. */
bool java_valid_key(const struct ddsi_sertype *type, const struct java_sample *key);
/* Serialize an instance-map key using the writer's selected representation. */
bool java_reencode_key(const struct ddsi_sertype *type, struct java_sample *sample, bool xcdr1);
/* Fills DDS-owned CDR storage directly, then applies the usual validation and key extraction.
   The callback must initialize every byte and must not retain the destination pointer. */
struct ddsi_serdata *java_serdata_from_buffer(const struct ddsi_sertype *type, size_t size,
    bool (*fill)(unsigned char *destination, void *arg), void *arg);
#endif
