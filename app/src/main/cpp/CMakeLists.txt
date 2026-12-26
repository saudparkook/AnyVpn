cmake_minimum_required(VERSION 3.22.1)
project(myvpn LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# The OpenVPN core is one very large translation unit: compile one file at a
# time so that machines with little RAM can still build it.
set_property(GLOBAL PROPERTY JOB_POOLS compile_pool=1)
set(CMAKE_JOB_POOL_COMPILE compile_pool)

set(TP ${CMAKE_CURRENT_SOURCE_DIR}/third_party)
set(OPENSSL_DIR ${TP}/openssl/${ANDROID_ABI})
if (NOT EXISTS ${OPENSSL_DIR}/lib/libssl.a)
    message(FATAL_ERROR "OpenSSL for ${ANDROID_ABI} is missing. Run tools/build-openssl.sh first.")
endif ()

add_library(ssl_static STATIC IMPORTED)
set_target_properties(ssl_static PROPERTIES IMPORTED_LOCATION ${OPENSSL_DIR}/lib/libssl.a)
add_library(crypto_static STATIC IMPORTED)
set_target_properties(crypto_static PROPERTIES IMPORTED_LOCATION ${OPENSSL_DIR}/lib/libcrypto.a)

add_library(ovpn SHARED
        ovpn_jni.cpp
        ${TP}/openvpn3/client/ovpncli.cpp
        ${TP}/openvpn3/openvpn/crypto/data_epoch.cpp
        ${TP}/lz4/lz4.c
        ${TP}/jsoncpp/src/json_reader.cpp
        ${TP}/jsoncpp/src/json_value.cpp
        ${TP}/jsoncpp/src/json_writer.cpp)

target_include_directories(ovpn PRIVATE
        ${TP}/openvpn3
        ${TP}/openvpn3/client
        ${TP}/asio/include
        ${TP}/lz4
        ${TP}/jsoncpp/include
        ${TP}/xxhash
        ${OPENSSL_DIR}/include)

target_compile_definitions(ovpn PRIVATE
        ASIO_STANDALONE
        USE_ASIO
        HAVE_LZ4
        HAVE_JSONCPP
        USE_OPENSSL
        OPENVPN_CORE_API_VISIBILITY_HIDDEN)

target_compile_options(ovpn PRIVATE -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(ovpn PRIVATE
        -Wl,--gc-sections
        -Wl,--exclude-libs,ALL
        # Required by Android 15+ devices with 16 KB memory pages.
        -Wl,-z,max-page-size=16384)
target_link_libraries(ovpn PRIVATE ssl_static crypto_static log)


# The secret of hermit configurations; app/build.gradle.kts makes the file when it is missing.
set(HERMIT_FILE ${CMAKE_CURRENT_SOURCE_DIR}/../../../../hermit.properties)
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS ${HERMIT_FILE})
file(STRINGS ${HERMIT_FILE} HERMIT_LINE REGEX "^hermit\\.key=[0-9a-f]+$")
string(REPLACE "hermit.key=" "" HERMIT_KEY "${HERMIT_LINE}")
add_library(hermit SHARED hermit_key.cpp)
target_compile_definitions(hermit PRIVATE HERMIT_KEY="${HERMIT_KEY}")
target_compile_options(hermit PRIVATE -fvisibility=hidden -g0)
target_link_options(hermit PRIVATE -Wl,-z,max-page-size=16384)
