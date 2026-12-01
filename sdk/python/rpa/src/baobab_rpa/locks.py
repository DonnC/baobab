"""Host-local advisory ownership. Cross-host account coordination belongs to the manager."""
import os
from .errors import ValidationError


class FileLease:
    def __init__(self, path, code="RUN_BUSY"):
        path.parent.mkdir(parents=True,exist_ok=True,mode=0o700)
        self.stream=path.open("a+b")
        try:
            if self.stream.tell()==0:
                self.stream.write(b"0"); self.stream.flush()
            self.stream.seek(0)
            if os.name=="nt":
                import msvcrt
                msvcrt.locking(self.stream.fileno(),msvcrt.LK_NBLCK,1)
            else:
                import fcntl
                fcntl.flock(self.stream,fcntl.LOCK_EX|fcntl.LOCK_NB)
        except OSError as error:
            self.stream.close()
            raise ValidationError(code,"Another local execution owns this run or account resource") from error

    @property
    def closed(self): return self.stream.closed

    def close(self): self.stream.close()
