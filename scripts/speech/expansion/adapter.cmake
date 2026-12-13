# Loaded only by the expansion project. Legacy speech runtimes also pin the
# top-level *.cmake recipes, so expansion-specific flags live here.
# Keep __FILE__ in diagnostics useful without embedding the builder's home directory.
if(CMAKE_CXX_COMPILER_ID MATCHES "Clang|GNU")
  add_compile_options("-ffile-prefix-map=${TRANSCRIBE_SOURCE}=transcribe.cpp"
                      "-ffile-prefix-map=${HEARTH_CPP}=common-jni/src/main/cpp")
endif()
if(APPLE)
  add_link_options("-Wl,-exported_symbol,_hearth_cohere_v2_backend_v1"
                   "-Wl,-exported_symbol,_hearth_cohere_v2_file_backend_v1")
endif()
