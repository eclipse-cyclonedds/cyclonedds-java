# Copyright(c) 2026 Contributors to the Eclipse Foundation
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License v. 2.0 which is available at
# http://www.eclipse.org/legal/epl-2.0, or the Eclipse Distribution License
# v. 1.0 which is available at
# http://www.eclipse.org/org/documents/edl-v10.php.
#
# SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause

# Each schema must fail with its diagnostic, without leaving the Java class that has the error.
function(reject name class schema diagnostic)
  file(REMOVE_RECURSE "${OUTPUT}/${name}")
  file(MAKE_DIRECTORY "${OUTPUT}/${name}")
  file(WRITE "${OUTPUT}/${name}.idl" "${schema}\n")
  execute_process(COMMAND "${IDLC}" -l "${BACKEND}" -o "${OUTPUT}/${name}" "${OUTPUT}/${name}.idl"
    RESULT_VARIABLE result ERROR_VARIABLE error)
  if(result EQUAL 0 OR NOT error MATCHES "${diagnostic}")
    message(FATAL_ERROR "Expected '${diagnostic}' for ${name}, got ${result}: ${error}")
  endif()
  if(EXISTS "${OUTPUT}/${name}/${class}.java")
    message(FATAL_ERROR "Backend left an invalid generated Java class for ${name}")
  endif()
endfunction()

set(TYPE "requires a scalar, string, enum or bitmask type")
reject(AnyMember M/Tag "module M { @annotation Tag { any value; }; };" "annotation member value ${TYPE}")
reject(ArrayMember M/Tag "module M { typedef long Pair[2]; @annotation Tag { Pair value; }; };" "annotation member value ${TYPE}")
reject(MemberNames m/Tag "@java_mapping(apply_naming_convention=JAVA_NAMING_CONVENTION) module M { @annotation Tag { long my_value; long myValue; }; };"
  "naming collision of myValue in annotation Tag")
reject(NestedName m/MyTag "@java_mapping(apply_naming_convention=JAVA_NAMING_CONVENTION) module M { @annotation my_tag { enum MyTag { ONE }; }; };"
  "naming collision of MyTag in annotation my_tag")
set(HIDDEN "in annotation Tag with a package or type that it uses")
reject(HidingConstant M/Tag "module M { @annotation Tag { enum Level { LOW, HIGH }; const long M = 1; Level level_name default HIGH; }; };" "naming collision of M ${HIDDEN}")
reject(HidingFlags M/Tag "module M { @annotation Tag { bitmask M { ONE }; const M ALL = 1; }; };" "naming collision of M ${HIDDEN}")
reject(HidingEnum M/Tag "module M { @annotation Tag { enum M { ONE }; M value; }; };" "naming collision of M ${HIDDEN}")
reject(HidingOther M/Tag "module N { enum E { ONE }; }; module M { @annotation Tag { const long N = 1; ::N::E value default ::N::ONE; }; };" "naming collision of N ${HIDDEN}")

reject(LongDouble M/Constants "module M { const long double PI = 3; };" "constant PI ${TYPE}")
reject(SecondLongDouble M/Constants "module M { const long OK = 1; const long double PI = 3; };" "constant PI ${TYPE}")
reject(LongDoubleMember M/Tag "module M { typedef long double Wide; @annotation Tag { const Wide PI = 3; long value; }; };" "constant PI ${TYPE}")

set(FLAGS "bitmask Flag { FIRST, SECOND }; @annotation Tag { Flag value; };")
reject(FlagDefault M/Mark "module M { ${FLAGS} @annotation Mark { Flag value default 5; }; };" "undefined flags 0x4 in a value of bitmask Flag")
reject(FlagValue M/Item "module M { ${FLAGS} @final struct Item { @Tag(8) long x; }; };" "undefined flags 0x8 in a value of bitmask Flag")
reject(FlagMember M/Item "module M { ${FLAGS} @final struct Item { @default(4) Flag x; }; };" "undefined flags 0x4 in a value of bitmask Flag")
reject(FlagConstant M/Constants "module M { ${FLAGS} const Flag VALUE = 4; };" "undefined flags 0x4 in a value of bitmask Flag")
reject(FlagPackage M/N/package-info "module M { ${FLAGS} @Tag(4) module N { @final struct Item { long x; }; }; };" "undefined flags 0x4 in a value of bitmask Flag")

# Limits of the core. A debug build of the core stops at an assertion for TypedefValue.
reject(SequenceMember M/Tag "module M { @annotation Tag { sequence<long> value; }; };" "syntax error")
reject(StructMember M/Tag "module M { @final struct Pair { long a; }; @annotation Tag { Pair value; }; };" "does not resolve to a valid constant type")
reject(TypedefDefault M/Tag "module M { typedef string Text; @annotation Tag { Text value default \"text\"; }; };" "loses the value of value")
reject(TypedefValue M/Item "module M { typedef long Number; @annotation Tag { Number value; }; @final struct Item { @Tag(5) long x; }; };" "loses the value of value|Assertion")
reject(NumberDefault M/Item "module M { typedef long Number; @final struct Item { @default(5) Number x; }; };" "loses the value of x")
reject(TextDefault M/Item "module M { typedef string Text; @final struct Item { @default(\"text\") Text x; }; };" "loses the value of x")

# The declarations of all blocks of a module count, and no class is written for a rejected schema.
set(CLASH "naming collision with constants container Numbers")
reject(ContainerType M/Numbers "module M { @java_mapping(constants_container=\"Numbers\") const long ONE = 1; }; module M { @final struct Numbers { long x; }; };" "${CLASH}")
reject(ContainerModule M/Numbers "module M { @java_mapping(constants_container=\"Numbers\") const long ONE = 1; }; module M { module Numbers { @final struct S { long x; }; }; };" "${CLASH}")
reject(ConstantsBeforeError M/Constants "@java_mapping(string_type=\"java.lang.Object\") module M { const string S = \"a\"; };" "string_type")
