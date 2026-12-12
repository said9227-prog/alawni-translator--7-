if(EXISTS "src/thread_pool.cc")
  file(READ "src/thread_pool.cc" _ct2_tp_content)
  string(FIND "${_ct2_tp_content}" "defined(__ANDROID__)" _has_android_guard)
  if(_has_android_guard EQUAL -1)
    string(REPLACE
      "#if !defined(__linux__) || defined(_OPENMP)"
      "#if !defined(__linux__) || defined(__ANDROID__) || defined(_OPENMP)"
      _ct2_tp_patched
      "${_ct2_tp_content}"
    )
    file(WRITE "src/thread_pool.cc" "${_ct2_tp_patched}")
  endif()
endif()
