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

function(hearth_apply_vulkan_bda_guard)
  find_program(HEARTH_PATCH_TOOL patch REQUIRED)
  set(patch_path "${CMAKE_CURRENT_FUNCTION_LIST_DIR}/../patches/ggml-vulkan-bda-guard.patch")
  set(vulkan_dir ggml/src/ggml-vulkan)
  set(original "${TRANSCRIBE_SOURCE}/${vulkan_dir}/ggml-vulkan.cpp")
  set(patch_input "${CMAKE_CURRENT_BINARY_DIR}/vendored/patch-input")
  set(patched_dir "${CMAKE_CURRENT_BINARY_DIR}/vendored/${vulkan_dir}")
  set(patched "${patched_dir}/ggml-vulkan.cpp")
  set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${patch_path}" "${original}")

  # Apply to a fresh build-tree copy and preserve the compiled source's timestamp
  # if configure runs again with the same inputs.
  file(MAKE_DIRECTORY "${patch_input}/${vulkan_dir}" "${patched_dir}")
  file(COPY_FILE "${original}" "${patch_input}/${vulkan_dir}/ggml-vulkan.cpp")
  execute_process(COMMAND "${HEARTH_PATCH_TOOL}" -p1 -d "${patch_input}" --batch --forward --fuzz=0 -i "${patch_path}"
    RESULT_VARIABLE patch_result OUTPUT_VARIABLE patch_output ERROR_VARIABLE patch_error)
  if(NOT patch_result STREQUAL "0")
    message(FATAL_ERROR "ggml-vulkan BDA guard patch failed (${patch_result}): ${patch_error}${patch_output}")
  endif()
  file(COPY_FILE "${patch_input}/${vulkan_dir}/ggml-vulkan.cpp" "${patched}" ONLY_IF_DIFFERENT)

  get_target_property(vulkan_sources ggml-vulkan SOURCES)
  if(NOT "ggml-vulkan.cpp" IN_LIST vulkan_sources)
    message(FATAL_ERROR "ggml-vulkan target does not contain the expected ggml-vulkan.cpp")
  endif()
  list(REMOVE_ITEM vulkan_sources ggml-vulkan.cpp)
  set_property(TARGET ggml-vulkan PROPERTY SOURCES ${vulkan_sources} "${patched}")
  target_include_directories(ggml-vulkan PRIVATE "${TRANSCRIBE_SOURCE}/${vulkan_dir}")
  if(CMAKE_CXX_COMPILER_ID MATCHES "Clang|GNU")
    target_compile_options(ggml-vulkan PRIVATE "-ffile-prefix-map=${patched_dir}=${vulkan_dir}")
  endif()
endfunction()

# This project include runs before the recipe sets its default compute backend
# and adds transcribe.cpp. Wait until the upstream target has been created.
function(hearth_configure_expansion_vulkan)
  if(HEARTH_SPEECH_ACCELERATION STREQUAL "vulkan")
    hearth_apply_vulkan_bda_guard()
  endif()
endfunction()
cmake_language(DEFER CALL hearth_configure_expansion_vulkan)
