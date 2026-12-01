import json
import tempfile
import unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from baobab_rpa import Workflow, LocalRunner, completed, ValidationError, AutomationError


def workflow():
    return Workflow(dict(name="isolated",version="0.1.0",start="first",nodes={
        "first":dict(implementation="first",outcomes={"DONE":"second"},resource="site",options={"resourceKeyInput":"account"}),
        "second":dict(implementation="second",outcomes={"DONE":"done"},resource="site",options={"resourceKeyInput":"account"})},ends=["done"]))


class LocalTest(unittest.TestCase):
    def test_parallel_runs_have_private_contexts_and_sessions(self):
        with tempfile.TemporaryDirectory() as directory:
            class Provider:
                def acquire_for(self,ctx): return {"account":ctx.input["account"]}
                def ensure_valid(self,resource): pass
                def release(self,resource): resource["closed"]=True
            def execute(account):
                sessions=[]
                def step(ctx):
                    self.assertEqual(account,ctx.resource["account"])
                    sessions.append(ctx.resource)
                    return completed("DONE",{"account":account})
                runner=LocalRunner(workflow(),dict(first=step,second=step),directory,inputs={"account":account},providers={"site":Provider()})
                try:
                    self.assertEqual("READY",runner.tick()["state"])
                    self.assertEqual("COMPLETED",runner.tick()["state"])
                    self.assertIs(sessions[0],sessions[1])
                    self.assertTrue(sessions[0]["closed"])
                    return runner.state["id"],sessions[0]
                finally: runner.close()
            with ThreadPoolExecutor(max_workers=4) as pool:
                result=list(pool.map(execute,["A","B","C","D"]))
            self.assertEqual(4,len({item[0] for item in result}))
            self.assertEqual(4,len({id(item[1]) for item in result}))

    def test_lock_and_crash_recovery_refuse_blind_replay(self):
        with tempfile.TemporaryDirectory() as directory:
            calls=[]
            runner=LocalRunner(workflow(),{},directory)
            try:
                with self.assertRaises(ValidationError): LocalRunner(workflow(),{},directory,run_id=runner.state["id"])
                runner.state["state"]="RUNNING"; runner.persist()
                run_id=runner.state["id"]
            finally: runner.close()
            reopened=LocalRunner(workflow(),dict(first=lambda _:calls.append(True)),directory,run_id=run_id)
            try:
                self.assertEqual("RECONCILING",reopened.tick()["state"])
                self.assertEqual([],calls)
            finally: reopened.close()

    def test_typed_failure_maps_to_no_effect_block_or_uncertainty(self):
        for error,state in [(ValidationError("BAD_INPUT","Known before effect"),"BLOCKED"),
                            (AutomationError("TARGET_LOST","Effect unknown"),"RECONCILING")]:
            with tempfile.TemporaryDirectory() as directory:
                spec=Workflow(dict(name="fail",version="1",start="run",nodes={"run":dict(implementation="run",outcomes={"DONE":"done"})},ends=["done"]))
                def handler(_): raise error
                runner=LocalRunner(spec,{"run":handler},directory)
                try: self.assertEqual(state,runner.tick()["state"])
                finally: runner.close()

    def test_configured_version_is_derived_not_duplicated(self):
        spec=workflow()
        self.assertEqual("isolated.first@0.1.0",spec.definition()["nodes"]["first"]["implementation"])
        changed=spec.definition(); changed["nodes"]["first"]["implementation"]="wrong"
        self.assertEqual("isolated.first@0.1.0",spec.definition()["nodes"]["first"]["implementation"])

    def test_account_exclusion_and_crash_quarantine_require_owning_cleanup(self):
        with tempfile.TemporaryDirectory() as directory:
            class Provider:
                def acquire(self): return object()
                def ensure_valid(self,resource): pass
                def release(self,resource): pass
            handlers={"first":lambda _:completed("DONE"),"second":lambda _:completed("DONE")}
            first=LocalRunner(workflow(),handlers,directory,inputs={"account":"A"},providers={"site":Provider()})
            second=LocalRunner(workflow(),handlers,directory,inputs={"account":"A"},providers={"site":Provider()})
            try:
                self.assertEqual("READY",first.tick()["state"])
                self.assertEqual("RESOURCE_BUSY",second.tick()["reason"])
                # Simulate process death without calling resource cleanup.
                first._resource_lease.close(); first._lock_file.close()
                first.session=None
                reopened=LocalRunner(workflow(),handlers,directory,run_id=first.state["id"],providers={"site":Provider()})
                try:
                    self.assertEqual("RECONCILING",reopened.state["state"])
                    second.retry("Owning process exited; inspect quarantine")
                    self.assertEqual("RESOURCE_QUARANTINED",second.tick()["reason"])
                    with self.assertRaises(ValidationError): second.confirm_cleanup("site:A","Not the owning run")
                    reopened.confirm_cleanup("site:A","Verified browser process and target session closed")
                    second.retry("Owning run verified external cleanup")
                    self.assertEqual("READY",second.tick()["state"])
                    self.assertEqual("COMPLETED",second.tick()["state"])
                finally: reopened.close()
            finally: first.close(); second.close()
