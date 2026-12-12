cmake_minimum_required(VERSION 3.22.1)
project(discordbridge)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(discord_partner_sdk REQUIRED CONFIG)

add_library(discordbridge SHARED discord_bridge.cpp)

# 16 KB page-size alignment (developer.android.com/16kb-page-size): only fixes our own library -
# the prebuilt discord_partner_sdk.so is Discord's to realign.
target_link_options(discordbridge PRIVATE "-Wl,-z,max-page-size=16384")

target_link_libraries(discordbridge
        discord_partner_sdk::discord_partner_sdk
        log)
