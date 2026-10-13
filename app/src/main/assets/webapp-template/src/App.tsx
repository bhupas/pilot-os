import { ChevronRightIcon, PlusIcon } from "lucide-react"
import { toast } from "sonner"

import { Button } from "@/components/ui/button"
import { Card } from "@/components/ui/card"
import { Item, ItemActions, ItemContent, ItemDescription, ItemGroup, ItemSeparator, ItemTitle } from "@/components/ui/item"
import { Toaster } from "@/components/ui/sonner"

// The launcher's look, as a starting point: a large title, what matters big, an accent section heading over a card
// of rows, the main action as a wide button, "add" as the floating button. Replace it with the app.
export default function App() {
  return (
    <div className="mx-auto flex min-h-svh max-w-xl flex-col gap-4 px-4 pt-6 pb-28">
      <h1 className="font-heading text-3xl font-bold tracking-tight">App</h1>
      <div>
        <div className="text-5xl font-bold">0</div>
        <div className="text-muted-foreground">Nothing yet</div>
      </div>
      <div className="mt-2 px-2 text-sm font-semibold text-primary">Recent</div>
      <Card className="py-0">
        <ItemGroup className="gap-0">
          <Item>
            <ItemContent>
              <ItemTitle>First row</ItemTitle>
              <ItemDescription>A muted line under it</ItemDescription>
            </ItemContent>
            <ItemActions>
              <ChevronRightIcon />
            </ItemActions>
          </Item>
          <ItemSeparator className="my-0" />
          <Item>
            <ItemContent>
              <ItemTitle>Second row</ItemTitle>
              <ItemDescription>Tap for details</ItemDescription>
            </ItemContent>
            <ItemActions>
              <ChevronRightIcon />
            </ItemActions>
          </Item>
        </ItemGroup>
      </Card>
      <Button size="lg" className="w-full" onClick={() => toast("Saved")}>
        Main action
      </Button>
      <Button size="icon-lg" className="fixed right-4 bottom-6 size-14 rounded-2xl shadow-lg" aria-label="Add">
        <PlusIcon className="size-6" />
      </Button>
      <Toaster position="bottom-center" />
    </div>
  )
}
