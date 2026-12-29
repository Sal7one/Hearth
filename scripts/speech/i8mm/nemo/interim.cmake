include("${CMAKE_CURRENT_LIST_DIR}/../../nemo-inject.cmake")

function(hearth_nemo_interim_language)
  if(NOT ANDROID OR NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "This NeMo recipe targets Android ARM64")
  endif()
  # The streaming decoder strips locale tokens before publishing text.
  # Upstream only copies them to final results. Expose the current set
  # through the same C API on drafts so Auto needs no script guessing.
  # Patch a build-tree copy, leaving the shared desktop checkout intact.
  get_target_property(asr_dir nemo_speech_asr SOURCE_DIR)
  get_target_property(asr_sources nemo_speech_asr SOURCES)
  set(original "${asr_dir}/recognizer.cpp")
  set(patched "${CMAKE_CURRENT_BINARY_DIR}/hearth_recognizer.cpp")
  set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${original}")
  file(READ "${original}" contents)
  set(anchor "        alt.transcript = u.transcript_so_far;")
  string(FIND "${contents}" "${anchor}" first)
  string(FIND "${contents}" "${anchor}" last REVERSE)
  if(first EQUAL -1 OR NOT first EQUAL last OR NOT original IN_LIST asr_sources)
    message(FATAL_ERROR "Review NeMo interim language forwarding after an upstream change")
  endif()
  string(REPLACE "${anchor}"
    "${anchor}\n        const auto& codes = runner_->detected_languages();\n        alt.language_codes.assign(codes.begin(), codes.end());"
    contents "${contents}")
  file(CONFIGURE OUTPUT "${patched}" CONTENT "${contents}" @ONLY NEWLINE_STYLE UNIX)
  list(TRANSFORM asr_sources REPLACE "^.*/recognizer[.]cpp$" "${patched}")
  set_property(TARGET nemo_speech_asr PROPERTY SOURCES "${asr_sources}")
endfunction()
cmake_language(DEFER CALL hearth_nemo_interim_language)
