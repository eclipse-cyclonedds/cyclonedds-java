# Copyright(c) 2026 Sven Trittler
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License v. 2.0 which is available at
# http://www.eclipse.org/legal/epl-2.0, or the Eclipse Distribution License
# v. 1.0 which is available at
# http://www.eclipse.org/org/documents/edl-v10.php.
#
# SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause

# Every schema must fail with its own diagnostic and must not leave generated classes behind.
function(reject name input expected)
  file(REMOVE_RECURSE "${OUTPUT}/${name}")
  file(MAKE_DIRECTORY "${OUTPUT}/${name}")
  execute_process(COMMAND "${IDLC}" -l "${BACKEND}" ${ARGN} -o "${OUTPUT}/${name}" "${input}"
    RESULT_VARIABLE result ERROR_VARIABLE error)
  string(FIND "${error}" "${expected}" position)
  if(result EQUAL 0 OR position EQUAL -1)
    message(FATAL_ERROR "Expected '${expected}' for ${name}, got ${result}: ${error}")
  endif()
  file(GLOB_RECURSE generated "${OUTPUT}/${name}/*.java")
  if(generated)
    message(FATAL_ERROR "Backend left invalid generated Java classes for ${name}: ${generated}")
  endif()
endfunction()
function(reject_text name text expected)
  file(WRITE "${OUTPUT}/${name}.idl" "${text}\n")
  reject("${name}" "${OUTPUT}/${name}.idl" "${expected}" ${ARGN})
endfunction()

reject(UnsupportedNaming "${INPUT_DIR}/UnsupportedNaming.idl" "naming collision between MyType and My_Type")
reject(UnsupportedLabel "${INPUT_DIR}/UnsupportedLabel.idl" "Case label value must be in range INT32_MIN")
reject(CoreWcharUnion "${INPUT_DIR}/CoreWcharUnion.idl" "wchar unions are not supported by the unmodified Cyclone DDS core")
reject(CoreWideAnnotation "${INPUT_DIR}/CoreWideAnnotation.idl" "syntax error")
reject(CoreRepeatedAnnotation "${INPUT_DIR}/CoreRepeatedAnnotation.idl" "Incompatible reapplication")
reject(CoreNegativeUnion "${INPUT_DIR}/CoreNegativeUnion.idl" "negative 64-bit union labels are not supported by the unmodified Cyclone DDS core")

set(JAVA_NAMES "@java_mapping(apply_naming_convention=JAVA_NAMING_CONVENTION)")
reject_text(StringType "@java_mapping(string_type=\"java.lang.Object\") module M { @final struct Text { string value; }; };"
  "string_type must be java.lang.String")
reject_text(TransientKey "module M { @final struct Item { @key @non_serialized long id; }; };"
  "@non_serialized requires a non-key struct member")
reject_text(Xcdr1Only "module M { @final @data_representation(XCDR1) struct Item { long id; }; };" "XCDR2 representation is required")
reject_text(ConstantsCollision "@java_mapping(constants_container=\"Numbers\") module M { const long ONE = 1; @final struct Numbers { long x; }; };"
  "naming collision with constants container Numbers")
reject_text(BlockCollision "${JAVA_NAMES} module M { @final struct my_type { long a; }; }; ${JAVA_NAMES} module M { @final struct MyType { double b; }; };"
  "naming collision between my_type and MyType")
reject_text(BlockGroupCollision "module M { @annotation Tag { long value default 1; }; }; module M { @final struct TagGroup { long x; }; };"
  "naming collision between Tag and TagGroup")
reject_text(BlockPackageCollision "module m { module MyType { struct S { long a; }; }; }; ${JAVA_NAMES} module m { struct my_type { long a; }; };"
  "naming collision between MyType and my_type")
reject_text(ContainerTakesGroup "module M { @annotation Tag { long value default 1; }; }; @java_mapping(constants_container=\"TagGroup\") module M { const long ONE = 1; };"
  "naming collision with constants container TagGroup")
reject_text(RootType "enum Color { RED }; module m { @final struct S { Color c; }; };"
  "S uses Color, which is outside any module")
reject_text(RootAnnotation "@annotation Tag { long v default 1; }; module n { @final @Tag(v=2) struct S { long x; }; };"
  "S uses Tag, which is outside any module")
reject_text(ClassHidesPackage "module p { enum E { A }; }; module m { @final struct p { long x; }; @final struct S { ::p::E e; }; };"
  "naming collision of p with a package that S uses")
reject_text(ContainerJava "@java_mapping(constants_container=\"java\") module M { const string S = \"a\"; };"
  "constants_container must not be java")
reject_text(RootInAnnotation "enum Color { RED }; module m { @annotation Tag { const ::Color C = ::RED; }; };"
  "Tag uses Color, which is outside any module")
reject_text(GroupHidesPackage "module TagGroup { enum E { A }; }; module m { @annotation Tag { long v default 1; }; @final struct S { ::TagGroup::E e; }; };"
  "naming collision of TagGroup with a package that S uses")
reject_text(ContainerHidesPackage "module k { enum E { A, B }; }; @java_mapping(constants_container=\"k\") module m { const ::k::E c = ::k::B; };"
  "naming collision of constants container k with a package that c uses")
reject_text(EnumeratorHidesPackage "module tags { enum Mood { CALM }; }; module x { @annotation Tag { ::tags::Mood mood; }; enum E { @Tag(mood=::tags::CALM) tags }; };"
  "naming collision of tags in enum E with a package that its annotations use")
reject_text(GroupCollision "module M { @annotation Tag { long value default 1; }; @final struct TagGroup { long x; }; };"
  "naming collision with annotation Group container")
reject_text(BranchCollision "${JAVA_NAMES} module M { @final union Item switch (long) { case 1: long my_value; case 2: long myValue; }; };"
  "naming collision between union branches")
reject_text(MemberCollision "${JAVA_NAMES} module M { @final struct Item { long my_value; long myValue; }; };"
  "naming collision between my_value and myValue")
# These are finite as double, but would become infinite in the type of the member.
reject_text(FloatMaximum "module M { @final struct Item { @max(1e300) float x; }; };" "maximum bound does not fit in float")
reject_text(FloatMinimum "module M { @final struct Item { @range(min=-1e300, max=1) float x; }; };" "minimum bound does not fit in float")
reject_text(FloatBranch "module M { @final union Item switch (long) { case 1: @max(1e39) float x; }; };"
  "maximum bound does not fit in float")
set(optional_key "cannot be optional")
reject_text(OptionalInKey "module M { @final struct P { @optional long o; }; @final struct T { @key P p; }; };" "${optional_key}")
reject_text(OptionalInKeySequence "module M { @final struct P { @optional long o; }; @final struct T { @key sequence<P> p; }; };" "${optional_key}")
reject_text(OptionalInKeyUnion "module M { @final struct P { @optional long o; }; @final union U switch (long) { case 1: P p; }; @final struct T { @key U u; }; };" "${optional_key}")
reject_text(OptionalInKeyBase "module M { @final struct B { @optional long o; }; @final struct P : B { long x; }; @final struct T { @key P p; }; };" "${optional_key}")
reject_text(ArrayDefault "module M { @final struct Item { @default(5) long x[3]; }; };" "@default is not supported for the array x")
# Core 11.1.1 cannot use a structure that inherits from another one as a key. Newer ones can.
file(WRITE "${OUTPUT}/DerivedKey.idl" "module M { @final struct Base { @key long x; }; @final struct Part : Base { long y; }; @final struct Item { @key sequence<Part> parts; }; };\n")
file(MAKE_DIRECTORY "${OUTPUT}/DerivedKeyCheck")
execute_process(COMMAND "${IDLC}" -l "${BACKEND}" -o "${OUTPUT}/DerivedKeyCheck" "${OUTPUT}/DerivedKey.idl"
  RESULT_VARIABLE result ERROR_VARIABLE error)
if((NOT REVISED_KEYS AND result EQUAL 0) OR
   (NOT result EQUAL 0 AND NOT error MATCHES "the key of Item contains a structure that inherits from another one"))
  message(FATAL_ERROR "Unexpected result for DerivedKey: ${error}")
endif()
reject_text(NoTypeInformation "module M { @final struct Item { long x; }; };" "XTypes type information is required; do not pass -t" -t)
