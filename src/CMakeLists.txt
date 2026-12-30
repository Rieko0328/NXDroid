# Common: logging, results, file IO. Linked statically into everything.
add_library(s2pc_common STATIC
    common/hos_log.c
    common/hos_file.c
    common/sha256.c
)
target_include_directories(s2pc_common PUBLIC ${CMAKE_CURRENT_SOURCE_DIR})

# Core: NSO and NRO parsing, LZ4, MOD0 relocation, instruction patching, ELF reading.
add_library(s2pc_core STATIC
    nso/lz4.c
    nso/nso.c
    nso/nro.c
    nso/mod0.c
    nso/elf2nso.c
    patch/patch.c
)
target_link_libraries(s2pc_core PUBLIC s2pc_common)

# switch2pc: the host-side inspection and packaging tool.
add_executable(switch2pc cli/main.c)
target_link_libraries(switch2pc PRIVATE s2pc_core)

# hosrun: the native ARM64 loader. The game binary runs inside this process.
if(S2PC_ARM64)
    add_executable(hosrun loader/main.c)
    target_link_libraries(hosrun PRIVATE s2pc_core hos_cpu
        -Wl,--no-as-needed ${S2PC_SERVICE_LIBS} -Wl,--as-needed)
    set(rpath "\$ORIGIN;\$ORIGIN/../shims/hos_cpu")
    foreach(lib ${S2PC_SERVICE_LIBS})
        set(rpath "${rpath};\$ORIGIN/../shims/${lib}")
    endforeach()
    set_target_properties(hosrun PROPERTIES
        BUILD_RPATH "${rpath}"
        INSTALL_RPATH "\$ORIGIN")
endif()

if(ANDROID)
    # NXDroid: the shared library the Android app loads (System.loadLibrary("nxdroid")).
    # It is hosrun's loader as a library: main.c is compiled with main renamed, and
    # android/jni/nxdroid_jni.c drives it from the app's Java thread.
    add_library(nxdroid SHARED loader/main.c ${CMAKE_SOURCE_DIR}/android/jni/nxdroid_jni.c)
    target_compile_definitions(nxdroid PRIVATE main=nxdroid_main)
    target_include_directories(nxdroid PRIVATE ${CMAKE_SOURCE_DIR}/shims/hos_cpu ${CMAKE_SOURCE_DIR}/shims/hos_gpu)
    target_link_libraries(nxdroid PRIVATE s2pc_core hos_cpu
        -Wl,--no-as-needed ${S2PC_SERVICE_LIBS} -Wl,--as-needed android)
    set_target_properties(nxdroid PROPERTIES OUTPUT_NAME nxdroid)
endif()
