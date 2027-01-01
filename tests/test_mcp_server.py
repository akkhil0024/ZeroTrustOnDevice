from zerotrust.core import IdentityIssuer, Principal, Evidence, ToolGateway
from zerotrust.mcp_server import LocalMCP

def test_mcp_boundary():
    issuer = IdentityIssuer()
    evidence = Evidence()
    server = LocalMCP(ToolGateway(issuer,evidence),issuer.issue(Principal("demo",("patient:read",),("demo-001",))))
    def call(method, params=None):
        return server.dispatch({"jsonrpc":"2.0","id":1,"method":method,"params":params or {}})
    assert "error" in call("tools/list")
    assert call("initialize")["result"]["protocolVersion"] == "2025-03-26"
    server.dispatch({"jsonrpc":"2.0","method":"notifications/initialized"})
    assert [t["name"] for t in call("tools/list")["result"]["tools"]] == ["read_demo_patient_summary"]
    for patient, denied in [("demo-001",False),("demo-002",True)]:
        assert call("tools/call",{"name":"read_demo_patient_summary","arguments":{"patient_id":patient}})["result"]["isError"] == denied
    assert call("tools/call",{"name":"export_demo_records","arguments":{"resource":"all"}})["result"]["isError"]
    assert Evidence.verify(evidence.events)
