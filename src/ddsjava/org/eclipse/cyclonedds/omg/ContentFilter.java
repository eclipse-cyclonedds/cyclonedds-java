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

import java.util.*;
import java.util.function.Function;
import org.eclipse.cyclonedds.core.cdr.CdrReader;

/** Compiled DDS SQL WHERE condition. Native predicates only call generated accessors. */
final class ContentFilter {
    private final CycloneTypeSupport<?> type;
    final String expression;
    final List<String> parameters;
    private final Function<Object,Object> condition;
    private volatile RuntimeException failure;
    ContentFilter(CycloneTypeSupport<?> type, String expression, List<String> parameters) {
        if (type.builtinKind != 0) throw Policies.unsupported("SQL predicates on built-in discovery data");
        this.type = type; this.expression = Objects.requireNonNull(expression, "Expression");
        this.parameters = List.copyOf(Objects.requireNonNull(parameters, "Parameters"));
        condition = compile(type.getType(), expression, this.parameters);
    }
    private static Function<Object,Object> compile(Class<?> type, String expression, List<String> parameters) {
        try { return SqlCondition.compile(type, expression, parameters); }
        catch (StackOverflowError error) { throw tooDeep(error); }
    }
    private static IllegalArgumentException tooDeep(StackOverflowError error) {
        return new IllegalArgumentException("The filter expression is nested too deeply", error);
    }
    /** An unknown result does not match, as in SQL. */
    public boolean matches(byte[] cdr) {
        try { return Boolean.TRUE.equals(condition.apply(type.binding().codec().read(new CdrReader(cdr)))); }
        catch (RuntimeException error) { failure = error; return false; }
        catch (StackOverflowError error) { failure = tooDeep(error); return false; }
    }
    void checkFailure() {
        RuntimeException error = failure;
        if (error != null) throw new IllegalArgumentException("Content filter evaluation failed", error);
    }
}
