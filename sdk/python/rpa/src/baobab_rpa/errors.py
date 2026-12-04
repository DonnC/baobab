class AutomationError(Exception):
    """Expected failure with explicit effect certainty; unknown is the safe default."""
    def __init__(self, code, message, *, effect="unknown"):
        if not code or effect not in {"none", "unknown"}:
            raise ValueError("A code and valid effect certainty are required")
        super().__init__(message)
        self.code, self.effect = code, effect


class ValidationError(AutomationError):
    def __init__(self, code, message):
        super().__init__(code, message, effect="none")


class TransientError(AutomationError):
    def __init__(self, message):
        super().__init__("TRANSIENT", message, effect="none")


class ControlRequested(AutomationError):
    def __init__(self, control):
        super().__init__("CONTROL_REQUESTED", "Execution control requested: " + control)
