cmake_minimum_required(VERSION 3.22)
project(wlbridge C)
add_library(wlbridge SHARED wlbridge.c)
# Pixel copies and compositing run per frame; debug builds would otherwise use -O0.
target_compile_options(wlbridge PRIVATE -O3 -Wall)
target_link_libraries(wlbridge android log)
# The built-in terminal (terminal/), see pty.c and vt.c: on libghostty-vt, which scripts/fetch-ghostty-vt.sh builds.
# Without it libterminal is noterminal.c, which fails to load, and the app offers foot only. CMake runs again when
# the script adds or replaces ghostty-vt/, which changes this folder.
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS ${CMAKE_CURRENT_SOURCE_DIR})
set(GHOSTTY_VT ${CMAKE_CURRENT_SOURCE_DIR}/ghostty-vt)
if(EXISTS ${GHOSTTY_VT}/${ANDROID_ABI}/libghostty-vt.a)
  add_library(ghostty-vt STATIC IMPORTED)
  set_target_properties(ghostty-vt PROPERTIES IMPORTED_LOCATION ${GHOSTTY_VT}/${ANDROID_ABI}/libghostty-vt.a)
  add_library(terminal SHARED pty.c vt.c)
  target_include_directories(terminal PRIVATE ${GHOSTTY_VT}/include)
  target_compile_definitions(terminal PRIVATE GHOSTTY_STATIC)
  target_compile_options(terminal PRIVATE -O2 -Wall)
  target_link_options(terminal PRIVATE -Wl,--gc-sections -Wl,--no-undefined)
  target_link_libraries(terminal ghostty-vt m)
else()
  add_library(terminal SHARED noterminal.c)
endif()
