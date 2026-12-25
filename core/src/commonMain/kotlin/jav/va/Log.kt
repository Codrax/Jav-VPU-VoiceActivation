package jav.va

enum class LogLevel { DEBUG, INFO, WARN, ERROR }

data class LogEntry(val time: Long, val level: LogLevel, val message: String)
