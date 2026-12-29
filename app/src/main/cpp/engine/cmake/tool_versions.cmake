# Tool versions are pinned once, in gradle/libs.versions.toml, for Gradle and CMake alike.
set(ENGINE_VERSION_CATALOG "${CMAKE_CURRENT_LIST_DIR}/../../../../../../gradle/libs.versions.toml")

function(engine_tool_version key out_variable)
    file(STRINGS "${ENGINE_VERSION_CATALOG}" line REGEX "^${key} = \"[^\"]+\"" LIMIT_COUNT 1)
    if(NOT line)
        message(FATAL_ERROR "No version for '${key}' in ${ENGINE_VERSION_CATALOG}")
    endif()
    string(REGEX REPLACE "^[^\"]+\"([^\"]+)\".*$" "\\1" version "${line}")
    set(${out_variable} "${version}" PARENT_SCOPE)
endfunction()
