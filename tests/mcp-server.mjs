import {Server} from '@modelcontextprotocol/sdk/server/index.js';
import {StdioServerTransport} from '@modelcontextprotocol/sdk/server/stdio.js';
import {ListToolsRequestSchema,CallToolRequestSchema,ListResourcesRequestSchema,ReadResourceRequestSchema,ListPromptsRequestSchema,GetPromptRequestSchema} from '@modelcontextprotocol/sdk/types.js';
export function fixture(){const server=new Server({name:'ADIS test fixture',version:'1.0.0'},{capabilities:{tools:{},resources:{},prompts:{}}});
server.setRequestHandler(ListToolsRequestSchema,async()=>({tools:[{name:'echo',description:'Test only',inputSchema:{type:'object',properties:{text:{type:'string'}},required:['text']}}]}));
server.setRequestHandler(CallToolRequestSchema,async request=>({content:[{type:'text',text:String(request.params.arguments?.text||'')}]}));
server.setRequestHandler(ListResourcesRequestSchema,async()=>({resources:[{uri:'adis-test://readme',name:'Readme',mimeType:'text/plain'}]}));
server.setRequestHandler(ReadResourceRequestSchema,async()=>({contents:[{uri:'adis-test://readme',text:'MCP resource verified'}]}));
server.setRequestHandler(ListPromptsRequestSchema,async()=>({prompts:[{name:'review',description:'Test prompt'}]}));
server.setRequestHandler(GetPromptRequestSchema,async()=>({messages:[{role:'user',content:{type:'text',text:'Review this test'}}]}));return server;}
if(process.argv.includes('--stdio'))await fixture().connect(new StdioServerTransport());
