add_library(discord_partner_sdk SHARED
        src/discord_sdk_generated.cpp)

set_target_properties(discord_partner_sdk PROPERTIES
        OUTPUT_NAME discord_partner_sdk
        CXX_STANDARD 17
        CXX_STANDARD_REQUIRED ON
        LINKER_LANGUAGE CXX)

target_include_directories(discord_partner_sdk PRIVATE third_party)
target_compile_options(discord_partner_sdk PRIVATE -Wall -Wextra -Wno-unused-parameter)

# libgxcore.so resolves its libdiscord_partner_sdk.so dependency by soname, so this
# library must be packaged next to it in the APK's native library directory. Gradle
# packages every shared library built here.
#
# Nothing else in the launcher links Discord, so this is the only provider of the
# soname in the APK.
target_link_libraries(discord_partner_sdk PRIVATE log)
