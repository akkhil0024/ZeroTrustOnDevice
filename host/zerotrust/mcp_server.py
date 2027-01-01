"""Local MCP stdio adapter. Credentials originate from the trusted launcher, never tool arguments."""
import json
import secrets
from .core import TOOLS, Denied

class LocalMCP:
    def __init__(self, gateway, token):
        self.gateway, self.token = gateway, token
        self.initialized = False
        self.ready = False
        self.trace = secrets.token_hex(12)

    def dispatch(self, request):
        if not isinstance(request, dict):
            return {"jsonrpc":"2.0","id":None,"error":{"code":-32600,"message":"Invalid request"}}
        rid = request.get("id")
        def error(code, message):
            return {"jsonrpc":"2.0","id":rid,"error":{"code":code,"message":message}}
        def ok(result):
            return {"jsonrpc":"2.0","id":rid,"result":result}
        method = request.get("method")
        params = request.get("params", {})
        if request.get("jsonrpc") != "2.0" or not isinstance(params, dict):
            return error(-32600,"Invalid request")
        if method == "notifications/initialized" and "id" not in request:
            self.ready = self.initialized
            return None
        if "id" not in request:
            return None
        if method == "initialize":
            if self.initialized:
                return error(-32600,"Already initialized")
            self.initialized = True
            return ok({"protocolVersion":"2025-03-26","capabilities":{"tools":{}},"serverInfo":{"name":"ztod-local","version":"0.1.0"}})
        if method == "ping":
            return ok({})
        if not self.ready:
            return error(-32000,"Not initialized")
        if method == "tools/list":
            try:
                claims = self.gateway.issuer.verify(self.token)
            except Denied:
                return error(-32000,"Unauthorized")
            return ok({"tools":[{"name":name,"description":"Synthetic demo only","inputSchema":{"type":"object","properties":{rule["arg"]:{"type":"string","maxLength":200}},"required":[rule["arg"]],"additionalProperties":False}} for name,rule in TOOLS.items() if name != "export_demo_records" and rule["scope"] in claims["scope"]]})
        if method == "tools/call":
            name, args = params.get("name"), params.get("arguments", {})
            if not isinstance(name,str) or not isinstance(args,dict):
                return error(-32602,"Invalid arguments")
            try:
                result = self.gateway.call(self.token,name,args,self.trace)
                return ok({"content":[{"type":"text","text":json.dumps(result)}],"isError":False})
            except Denied as exc:
                return ok({"content":[{"type":"text","text":exc.code}],"isError":True})
        return error(-32601,"Method not found")

def serve(server, reader, writer):
    while True:
        line = reader.readline(65537)
        if not line:
            break
        if len(line)>65536:
            break
        try:
            response = server.dispatch(json.loads(line))
        except (ValueError, RecursionError):
            response = {"jsonrpc":"2.0","id":None,"error":{"code":-32700,"message":"Parse error"}}
        if response is not None:
            writer.write(json.dumps(response)+"\n")
            writer.flush()

def main():
    import sys
    from .core import IdentityIssuer, Principal, Evidence, ToolGateway
    issuer = IdentityIssuer()
    token = issuer.issue(Principal("local-demo",("patient:read","docs:read"),("demo-001",)))
    serve(LocalMCP(ToolGateway(issuer,Evidence()),token),sys.stdin,sys.stdout)

if __name__ == "__main__":
    main()
