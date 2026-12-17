cmake_minimum_required(VERSION 3.22.1)
project(aisuit LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(aisuit SHARED native-lib.cpp)

find_library(log-lib log)
target_link_libraries(aisuit ${log-lib})
